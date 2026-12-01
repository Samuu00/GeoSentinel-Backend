// Service degli skipass: prenotazione con controllo giorno per giorno, lettura e annullamento. Gli skipass dello stesso
// impianto sono serializzati da un lock pessimistico, come le prenotazioni dei rifugi.
package it.unical.geosentinel.ski.application;

import it.unical.geosentinel.payment.application.PaymentClosedEvent;
import it.unical.geosentinel.payment.application.PaymentService;
import it.unical.geosentinel.payment.application.PaymentSucceededEvent;
import it.unical.geosentinel.payment.application.dto.PaymentView;
import it.unical.geosentinel.payment.domain.PaymentStatus;
import it.unical.geosentinel.payment.domain.PaymentTarget;
import it.unical.geosentinel.payment.domain.PaymentTargetType;
import it.unical.geosentinel.shared.domain.exception.BusinessRuleViolationException;
import it.unical.geosentinel.shared.domain.exception.CapacityExceededException;
import it.unical.geosentinel.shared.domain.exception.IdempotencyKeyReusedException;
import it.unical.geosentinel.shared.domain.exception.ResortClosedException;
import it.unical.geosentinel.shared.domain.exception.ResourceNotFoundException;
import it.unical.geosentinel.ski.application.dto.SkiViews.SkiPassCommand;
import it.unical.geosentinel.ski.application.dto.SkiViews.SkiPassResult;
import it.unical.geosentinel.ski.application.dto.SkiViews.SkiPassView;
import it.unical.geosentinel.ski.domain.SkiPassBooking;
import it.unical.geosentinel.ski.domain.SkiPassStatus;
import it.unical.geosentinel.ski.domain.SkiResort;
import it.unical.geosentinel.ski.infrastructure.persistence.SkiPassBookingRepository;
import it.unical.geosentinel.ski.infrastructure.persistence.SkiResortRepository;
import org.springframework.context.event.EventListener;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDate;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Logica degli skipass. Le chiamate al provider di pagamento stanno in {@link SkiPassCheckoutService}, fuori da ogni
 * transazione.
 */
@Service
public class SkiPassService {
    /** Skipass attivi al massimo per utente: un solo account non può prendersi tutti i posti. */
    static final int MAX_ACTIVE_PASSES_PER_USER = 5;
    /** Stati che occupano posti e contano nel limite per utente. */
    private static final Set<SkiPassStatus> ACTIVE_STATUSES = Set.of(SkiPassStatus.CONFIRMED, SkiPassStatus.PENDING_PAYMENT);

    private final SkiResortRepository resortRepository;
    private final SkiPassBookingRepository passRepository;
    private final PaymentService paymentService;
    private final Clock clock;

    public SkiPassService(SkiResortRepository resortRepository, SkiPassBookingRepository passRepository,
                          PaymentService paymentService, Clock clock) {
        this.resortRepository = resortRepository;
        this.passRepository = passRepository;
        this.paymentService = paymentService;
        this.clock = clock;
    }

    /**
     * Prenota uno skipass. Ordine: lock sull'impianto → chiave di idempotenza → date → giorni aperti → limite per utente →
     * posti giorno per giorno. La chiave si cerca dopo il lock (due ritentativi simultanei si mettono in fila) e prima
     * delle date, così un ritentativo tardivo restituisce comunque lo skipass già creato.
     *
     * @param userId         utente autenticato
     * @param idempotencyKey chiave inviata dal client
     * @param cmd            impianto, giorni e sciatori
     * @return lo skipass e l'indicazione se è stato creato ora
     * @throws ResourceNotFoundException      se l'impianto non esiste
     * @throws IdempotencyKeyReusedException  se la chiave è già stata usata per una richiesta diversa
     * @throws BusinessRuleViolationException se le date non sono valide, gli skipass non sono in vendita o sono troppi
     * @throws ResortClosedException          se in uno dei giorni l'impianto non è aperto
     * @throws CapacityExceededException      se in uno dei giorni non ci sono abbastanza posti
     */
    @Transactional
    @PreAuthorize("hasRole('HIKER')")
    public SkiPassResult book(UUID userId, UUID idempotencyKey, SkiPassCommand cmd) {
        SkiResort resort = resortRepository.findByIdForUpdate(cmd.resortId())
                .orElseThrow(() -> new ResourceNotFoundException("SkiResort", cmd.resortId()));
        Optional<SkiPassBooking> existing = passRepository.findByUserIdAndIdempotencyKey(userId, idempotencyKey);
        if (existing.isPresent()) {
            SkiPassBooking previous = existing.get();
            if (!previous.isSameRequest(cmd.resortId(), cmd.firstDay(), cmd.lastDay(), cmd.skiers())) {
                throw new IdempotencyKeyReusedException();
            }
            return new SkiPassResult(view(previous), false);
        }

        LocalDate today = today();
        if (cmd.firstDay().isBefore(today) || cmd.firstDay().isAfter(today.plusDays(SkiResortService.MAX_DAYS_AHEAD))) {
            throw new BusinessRuleViolationException("The first day must be from today to " + SkiResortService.MAX_DAYS_AHEAD + " days ahead");
        }
        // Il costruttore limita la durata: da qui in poi i giorni sono al massimo 7.
        SkiPassBooking pass = new SkiPassBooking(resort, userId, idempotencyKey, cmd.firstDay(), cmd.lastDay(), cmd.skiers());
        cmd.firstDay().datesUntil(cmd.lastDay().plusDays(1)).filter(day -> !resort.statusOn(day).isOpen()).findFirst()
                .ifPresent(day -> { throw new ResortClosedException(day); });
        if (resort.getDailyCapacity() == null) {
            throw new BusinessRuleViolationException("Ski passes are not on sale for this resort");
        }
        // Limite noto, come per i rifugi: il lock è sull'impianto, quindi richieste simultanee su impianti diversi
        // possono superare il tetto di qualche unità.
        if (passRepository.countByUserIdAndStatusInAndLastDayGreaterThanEqual(userId, ACTIVE_STATUSES, today) >= MAX_ACTIVE_PASSES_PER_USER) {
            throw new BusinessRuleViolationException("Too many active ski passes: at most " + MAX_ACTIVE_PASSES_PER_USER);
        }
        int available = resort.getDailyCapacity() - Collections.max(passRepository.skiersPerDay(resort.getId(), cmd.firstDay(), cmd.lastDay()));
        if (cmd.skiers() > available) {
            throw CapacityExceededException.skiPass(resort.getId(), cmd.skiers(), available);
        }

        boolean payable = paymentService.isPayable(pass.getTotalPriceCents());
        if (payable) {
            pass.awaitPayment();
        }
        SkiPassBooking saved = passRepository.save(pass);
        if (payable) {
            paymentService.register(userId, PaymentTarget.skiPass(saved.getId()), saved.getTotalPriceCents());
        }
        return new SkiPassResult(view(saved), true);
    }

    /**
     * Annulla uno skipass. Se ha un pagamento aperto qui si chiede solo di chiuderlo: lo skipass si annulla quando il
     * provider conferma (vedi {@link SkiPassCheckoutService#cancel}).
     *
     * @param userId utente autenticato
     * @param passId skipass
     * @throws ResourceNotFoundException      se non esiste o è di un altro utente
     * @throws BusinessRuleViolationException se non si può più annullare
     */
    @Transactional
    public void cancel(UUID userId, UUID passId) {
        SkiPassBooking pass = load(userId, passId);
        PaymentView payment = paymentOf(pass);
        if (pass.getStatus() == SkiPassStatus.CANCELLED || payment != null && payment.status() == PaymentStatus.CLOSING) {
            return;
        }
        pass.requireCancellable(today());
        if (payment == null || payment.status() == PaymentStatus.EXPIRED || payment.status() == PaymentStatus.REFUNDED) {
            pass.close();
        } else {
            paymentService.requestClose(PaymentTargetType.SKI_PASS_BOOKING, List.of(passId));
        }
    }

    /**
     * Annulla gli skipass futuri di un utente, durante la cancellazione dell'account. I pagamenti si chiudono o si
     * rimborsano dopo il commit, con il job.
     *
     * @param userId utente da cancellare
     */
    @Transactional
    public void cancelAllFutureOf(UUID userId) {
        LocalDate today = today();
        List<SkiPassBooking> toCancel = passRepository.findByUserIdAndStatusIn(userId, ACTIVE_STATUSES).stream()
                .filter(p -> p.isCancellable(today))
                .toList();
        // Prima i pagamenti e poi gli skipass, come ovunque (PaymentService).
        paymentService.requestClose(PaymentTargetType.SKI_PASS_BOOKING, toCancel.stream().map(SkiPassBooking::getId).toList());
        toCancel.forEach(SkiPassBooking::close);
    }

    /** Conferma lo skipass pagato, nella transazione che registra l'incasso. */
    @EventListener
    @Transactional(propagation = Propagation.MANDATORY)
    public void onPaymentSucceeded(PaymentSucceededEvent event) {
        ifSkiPass(event.target(), SkiPassBooking::confirmPayment);
    }

    /** Annulla lo skipass il cui pagamento è scaduto o è stato rimborsato, nella stessa transazione. */
    @EventListener
    @Transactional(propagation = Propagation.MANDATORY)
    public void onPaymentClosed(PaymentClosedEvent event) {
        ifSkiPass(event.target(), SkiPassBooking::close);
    }

    private void ifSkiPass(PaymentTarget target, Consumer<SkiPassBooking> change) {
        if (target.type() == PaymentTargetType.SKI_PASS_BOOKING) {
            passRepository.findById(target.id()).ifPresent(change);
        }
    }

    /**
     * @param userId utente autenticato
     * @param passId skipass
     * @return lo skipass
     * @throws ResourceNotFoundException se non esiste o è di un altro utente
     */
    @Transactional(readOnly = true)
    public SkiPassView get(UUID userId, UUID passId) {
        return view(load(userId, passId));
    }

    /**
     * @param userId   utente autenticato
     * @param pageable paginazione e ordinamento
     * @return la pagina degli skipass dell'utente
     */
    @Transactional(readOnly = true)
    public Page<SkiPassView> list(UUID userId, Pageable pageable) {
        Page<SkiPassBooking> page = passRepository.findByUserId(userId, pageable);
        Map<UUID, PaymentView> payments = paymentService.viewsOf(PaymentTargetType.SKI_PASS_BOOKING,
                page.getContent().stream().map(SkiPassBooking::getId).toList());
        LocalDate today = today();
        return page.map(p -> SkiPassView.from(p, payments.get(p.getId()), today));
    }

    /** 404 anche per uno skipass altrui: un 403 rivelerebbe che esiste. */
    private SkiPassBooking load(UUID userId, UUID passId) {
        return passRepository.findByIdAndUserId(passId, userId).orElseThrow(() -> new ResourceNotFoundException("SkiPass", passId));
    }

    private PaymentView paymentOf(SkiPassBooking pass) {
        if (pass.getTotalPriceCents() == null) {
            return null;
        }
        return paymentService.viewsOf(PaymentTargetType.SKI_PASS_BOOKING, List.of(pass.getId())).get(pass.getId());
    }

    private SkiPassView view(SkiPassBooking pass) {
        return SkiPassView.from(pass, paymentOf(pass), today());
    }

    private LocalDate today() {
        return LocalDate.now(clock.withZone(SkiResort.ZONE));
    }
}
