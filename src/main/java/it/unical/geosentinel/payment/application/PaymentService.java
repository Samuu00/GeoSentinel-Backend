// Service dei pagamenti: avvio, riconciliazione con il provider, chiusura e rimborso. Non conosce le
// prenotazioni: le feature che lo usano ascoltano PaymentSucceededEvent e PaymentClosedEvent.
package it.unical.geosentinel.payment.application;

import it.unical.geosentinel.payment.application.dto.PaymentView;
import it.unical.geosentinel.payment.application.port.PaymentProvider;
import it.unical.geosentinel.payment.application.port.PaymentProvider.CheckoutSession;
import it.unical.geosentinel.payment.application.port.PaymentProvider.ProviderStatus;
import it.unical.geosentinel.payment.domain.Payment;
import it.unical.geosentinel.payment.domain.PaymentMethod;
import it.unical.geosentinel.payment.domain.PaymentStatus;
import it.unical.geosentinel.payment.domain.PaymentTarget;
import it.unical.geosentinel.payment.domain.PaymentTargetType;
import it.unical.geosentinel.payment.infrastructure.persistence.PaymentRepository;
import it.unical.geosentinel.shared.domain.exception.PaymentExpiredException;
import it.unical.geosentinel.shared.domain.exception.PaymentUnavailableException;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Logica dei pagamenti (ADR-0029). Due regole valgono ovunque:
 * <ul>
 *   <li>nessuna chiamata al provider dentro una transazione: i metodi che lo chiamano lo controllano e
 *       usano transazioni brevi solo per scrivere l'esito. Non si usa la propagazione {@code NEVER}: apre
 *       comunque un ambito di sincronizzazione, e le riletture darebbero l'entità vecchia in cache;</li>
 *   <li>nelle transazioni si scrive prima il pagamento e poi la prenotazione, per non creare deadlock.</li>
 * </ul>
 */
@Service
@EnableConfigurationProperties(PaymentProperties.class)
public class PaymentService {
    /** Importo minimo di Stripe per l'euro: sotto, si paga in rifugio. */
    static final int MIN_AMOUNT_CENTS = 50;
    /** Durata di un pagamento. La fa rispettare il job, che chiude la sessione. */
    static final Duration TTL = Duration.ofMinutes(35);
    /**
     * Quanto la sessione di Stripe dura più del pagamento. Stripe vuole almeno 30 minuti dalla creazione, quindi il
     * metodo si può scegliere fino all'ultimo; il minuto in più copre la differenza tra gli orologi.
     */
    static final Duration PROVIDER_MARGIN = Duration.ofMinutes(31);
    /** Quante volte si rilegge il pagamento se un'altra richiesta lo cambia nel frattempo. */
    private static final int MAX_ROUNDS = 5;

    private final PaymentRepository paymentRepository;
    private final PaymentProvider provider;
    private final PaymentProperties properties;
    private final ApplicationEventPublisher events;
    private final TransactionTemplate transactions;
    private final Clock clock;

    public PaymentService(PaymentRepository paymentRepository, PaymentProvider provider, PaymentProperties properties,
                          ApplicationEventPublisher events, PlatformTransactionManager transactionManager, Clock clock) {
        this.paymentRepository = paymentRepository;
        this.provider = provider;
        this.properties = properties;
        this.events = events;
        this.transactions = new TransactionTemplate(transactionManager);
        this.clock = clock;
    }

    /**
     * @param amountCents totale della prenotazione, anche {@code null}
     * @return {@code true} se si paga online
     */
    public boolean isPayable(Integer amountCents) {
        return properties.enabled() && amountCents != null && amountCents >= MIN_AMOUNT_CENTS;
    }

    /**
     * Registra un pagamento in attesa, nella transazione che crea la prenotazione. Scrive solo nel database.
     *
     * @param userId      chi paga
     * @param target      prenotazione
     * @param amountCents importo
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void register(UUID userId, PaymentTarget target, int amountCents) {
        Instant now = clock.instant();
        // Al secondo: Stripe vuole expires_at in secondi.
        Instant expiresAt = Instant.ofEpochSecond(now.plus(TTL).getEpochSecond());
        paymentRepository.save(new Payment(userId, target, amountCents, now, expiresAt));
    }

    /**
     * Apre la pagina di pagamento con il metodo scelto. Con lo stesso metodo di prima la pagina è la stessa; con un altro
     * si chiude la precedente e, se risulta pagata, si conferma la prenotazione senza aprirne una nuova. Non fa nulla se
     * il pagamento non è più in attesa. Se torna senza eccezioni e il pagamento è ancora in attesa, una pagina c'è.
     * <p>
     * Ordine: si toglie la sessione chiusa, si registra la scelta, si crea la sessione, la si salva. Ogni passo è un
     * {@code UPDATE} condizionale sul tentativo, quindi di due richieste in gara una sola salva la sua sessione e
     * l'altra chiude la propria, che non è stata consegnata a nessuno.
     *
     * @param target      prenotazione da pagare
     * @param method      metodo scelto
     * @param description testo mostrato nella pagina, identico a ogni ritentativo
     * @throws PaymentExpiredException     se il tempo per pagare è finito
     * @throws PaymentUnavailableException se il provider non risponde o non ha ancora deciso un pagamento precedente
     */
    public void startCheckout(PaymentTarget target, PaymentMethod method, String description) {
        requireNoTransaction();
        for (int round = 0; round < MAX_ROUNDS; round++) {
            Payment payment = find(target).orElse(null);
            if (payment == null || payment.getStatus() != PaymentStatus.PENDING) {
                return;
            }
            if (!clock.instant().isBefore(payment.getExpiresAt())) {
                // Chiude la sessione, oppure scopre che è stata pagata in tempo.
                reconcile(payment);
                switch (find(target).orElseThrow().getStatus()) {
                    case PAID -> { return; }
                    case PENDING -> throw new PaymentUnavailableException("The previous payment is still being processed", null);
                    default -> throw new PaymentExpiredException();
                }
            }
            String ref = payment.getProviderRef();
            if (ref == null) {
                if (createSession(payment, method, description)) {
                    return;
                }
            } else if (payment.getMethod() == method) {
                // La sessione salvata potrebbe essere già pagata o chiusa: in questo caso l'URL non serve più.
                reconcile(payment);
                Payment current = find(target).orElseThrow();
                if (current.getStatus() == PaymentStatus.PENDING && ref.equals(current.getProviderRef())) {
                    return;
                }
            } else {
                closeToChangeMethod(payment, ref);
            }
        }
        throw new PaymentUnavailableException("Too many concurrent checkout requests", null);
    }

    /**
     * Crea e salva la sessione di un pagamento che non ne ha.
     *
     * @return {@code true} se la sessione è quella salvata; {@code false} se ha vinto un'altra richiesta
     */
    private boolean createSession(Payment payment, PaymentMethod method, String description) {
        int attempt = payment.getCheckoutAttempt();
        // Stesso metodo: la scelta è già registrata e la creazione si ripete con la stessa chiave.
        if (payment.getMethod() != method) {
            if (paymentRepository.chooseMethod(payment.getId(), attempt, method) == 0) {
                return false;
            }
            attempt++;
        }
        CheckoutSession session = provider.createCheckout(payment.getId(), attempt, method, payment.getAmountCents(), description,
                payment.getExpiresAt().plus(PROVIDER_MARGIN));
        if (paymentRepository.attachSession(payment.getId(), attempt, session.providerRef(), session.checkoutUrl()) == 1) {
            return true;
        }
        // Una richiesta gemella può aver già salvato questa stessa sessione: allora non va chiusa.
        if (session.providerRef().equals(find(payment.target()).orElseThrow().getProviderRef())) {
            return true;
        }
        provider.expire(session.providerRef());
        return false;
    }

    /** Chiude la sessione dell'altro metodo; se è stata pagata conferma la prenotazione. */
    private void closeToChangeMethod(Payment payment, String ref) {
        switch (provider.expire(ref)) {
            case PAID -> apply(paymentRepository::markPaid, payment, new PaymentSucceededEvent(payment.target()));
            case EXPIRED -> paymentRepository.dropSession(payment.getId(), ref);
            // Completata ma non ancora incassata: con una seconda sessione si potrebbe pagare due volte.
            case OPEN -> throw new PaymentUnavailableException("The previous payment is still being processed", null);
        }
    }

    /**
     * Allinea un pagamento in attesa con il provider; non fa nulla negli altri stati.
     *
     * @param target prenotazione
     */
    public void sync(PaymentTarget target) {
        find(target).filter(p -> p.getStatus() == PaymentStatus.PENDING).ifPresent(this::reconcile);
    }

    /**
     * Chiede la chiusura dei pagamenti di alcune prenotazioni, nella transazione del chiamante. La sessione si
     * chiude, o il pagamento si rimborsa, dopo il commit con {@link #settle}; se non riesce ci pensa il job.
     *
     * @param type      tipo di prenotazione
     * @param targetIds prenotazioni
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void requestClose(PaymentTargetType type, Collection<UUID> targetIds) {
        if (!targetIds.isEmpty()) {
            paymentRepository.requestClose(type, targetIds);
        }
    }

    /**
     * Porta a termine la chiusura di un pagamento: chiude la sessione o rimborsa. Non fa nulla se il pagamento
     * non è in chiusura.
     *
     * @param target prenotazione
     */
    public void settle(PaymentTarget target) {
        find(target).filter(p -> p.getStatus() == PaymentStatus.CLOSING).ifPresent(this::reconcile);
    }

    /**
     * Allinea un pagamento con il provider, per il job.
     *
     * @param paymentId pagamento
     */
    public void reconcile(UUID paymentId) {
        paymentRepository.findById(paymentId).ifPresent(this::reconcile);
    }

    /** Porta un pagamento in attesa o in chiusura nello stato che risulta al provider. */
    private void reconcile(Payment payment) {
        requireNoTransaction();
        boolean closing = payment.getStatus() == PaymentStatus.CLOSING;
        if (!closing && payment.getStatus() != PaymentStatus.PENDING) {
            return;
        }
        boolean mustEnd = closing || !clock.instant().isBefore(payment.getExpiresAt());
        String ref = payment.getProviderRef();
        if (ref == null) {
            // Nessuno ha l'URL di una sessione aperta, quindi nessuno può pagare.
            if (mustEnd) {
                expireWithoutSession(payment);
            }
            return;
        }
        ProviderStatus remote = mustEnd ? provider.expire(ref) : provider.fetchStatus(ref);
        switch (remote) {
            case PAID -> {
                // Una sessione pagata non può essere stata sostituita: si sostituisce solo dopo averla chiusa.
                if (closing) {
                    provider.refund(ref, payment.getId());
                    apply(paymentRepository::markRefunded, payment, new PaymentClosedEvent(payment.target()));
                } else {
                    apply(paymentRepository::markPaid, payment, new PaymentSucceededEvent(payment.target()));
                }
            }
            case EXPIRED -> {
                if (mustEnd) {
                    apply((id, now) -> paymentRepository.markExpired(id, payment.getStatus(), ref), payment,
                            new PaymentClosedEvent(payment.target()));
                } else {
                    // Chiusa per cambiare metodo: c'è ancora tempo, la prenotazione resta in attesa.
                    paymentRepository.dropSession(payment.getId(), ref);
                }
            }
            case OPEN -> { /* si può ancora pagare */ }
        }
    }

    private void expireWithoutSession(Payment payment) {
        apply((id, now) -> paymentRepository.markExpiredWithoutSession(id, payment.getStatus()), payment,
                new PaymentClosedEvent(payment.target()));
    }

    /** Aggiornamento di stato che restituisce il numero di righe cambiate. */
    private interface Transition {
        int apply(UUID paymentId, Instant now);
    }

    /** Scrive il cambio di stato e, solo se è avvenuto davvero, pubblica l'evento nella stessa transazione. */
    private void apply(Transition transition, Payment payment, Object event) {
        transactions.executeWithoutResult(tx -> {
            if (transition.apply(payment.getId(), clock.instant()) == 1) {
                events.publishEvent(event);
            }
        });
    }

    /**
     * @param type      tipo di prenotazione
     * @param targetIds prenotazioni
     * @return i pagamenti esistenti, per id della prenotazione
     */
    @Transactional(readOnly = true)
    public Map<UUID, PaymentView> viewsOf(PaymentTargetType type, Collection<UUID> targetIds) {
        if (targetIds.isEmpty()) {
            return Map.of();
        }
        return paymentRepository.findByTargetTypeAndTargetIdIn(type, targetIds).stream()
                .map(PaymentView::from)
                .collect(Collectors.toMap(PaymentView::targetId, Function.identity()));
    }

    /**
     * @param limit numero massimo di risultati
     * @return i pagamenti da allineare con il provider, dal più vecchio
     */
    @Transactional(readOnly = true)
    public List<UUID> openPaymentIds(int limit) {
        return paymentRepository.findByStatusInOrderByExpiresAt(
                List.of(PaymentStatus.PENDING, PaymentStatus.CLOSING), Limit.of(limit)).stream().map(Payment::getId).toList();
    }

    /**
     * Stacca i pagamenti da un account cancellato: le righe restano per la contabilità.
     *
     * @param userId utente
     */
    @Transactional
    public void deleteAllOf(UUID userId) {
        paymentRepository.detachUser(userId);
    }

    private static void requireNoTransaction() {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("The payment provider must not be called inside a transaction");
        }
    }

    private Optional<Payment> find(PaymentTarget target) {
        return paymentRepository.findByTargetTypeAndTargetId(target.type(), target.id());
    }
}
