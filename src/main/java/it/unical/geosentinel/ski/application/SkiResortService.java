// Service degli impianti sciistici: lettura pubblica con lo stato di oggi, disponibilità degli skipass giorno per giorno
// e impostazioni del gestore.
package it.unical.geosentinel.ski.application;

import it.unical.geosentinel.payment.application.PaymentService;
import it.unical.geosentinel.shared.domain.exception.BusinessRuleViolationException;
import it.unical.geosentinel.shared.domain.exception.CapacityExceededException;
import it.unical.geosentinel.shared.domain.exception.OptimisticConflictException;
import it.unical.geosentinel.shared.domain.exception.ResourceNotFoundException;
import it.unical.geosentinel.shared.web.geo.GeometryMapper;
import it.unical.geosentinel.ski.application.dto.SkiViews.SkiDayView;
import it.unical.geosentinel.ski.application.dto.SkiViews.SkiPassAvailabilityView;
import it.unical.geosentinel.ski.application.dto.SkiViews.SkiResortSettings;
import it.unical.geosentinel.ski.application.dto.SkiViews.SkiResortView;
import it.unical.geosentinel.ski.domain.SkiPassBooking;
import it.unical.geosentinel.ski.domain.SkiResort;
import it.unical.geosentinel.ski.domain.SkiResortStatus;
import it.unical.geosentinel.ski.infrastructure.persistence.SkiPassBookingRepository;
import it.unical.geosentinel.ski.infrastructure.persistence.SkiResortRepository;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;

/**
 * Logica degli impianti sciistici. Gli impianti arrivano dall'import di OpenStreetMap: nessuna API li crea.
 */
@Service
public class SkiResortService {
    /** Raggio massimo della ricerca, in metri. */
    private static final double MAX_SEARCH_RADIUS_METERS = 50_000.0;
    /** Giorni al massimo in una richiesta di disponibilità: la rotta è pubblica. */
    static final int MAX_AVAILABILITY_DAYS = 31;
    /** Massimo anticipo, in giorni, del primo giorno. */
    static final int MAX_DAYS_AHEAD = 365;

    private final SkiResortRepository resortRepository;
    private final SkiPassBookingRepository passRepository;
    private final PaymentService paymentService;
    private final GeometryMapper geometryMapper;
    private final Clock clock;

    public SkiResortService(SkiResortRepository resortRepository, SkiPassBookingRepository passRepository,
                            PaymentService paymentService, GeometryMapper geometryMapper, Clock clock) {
        this.resortRepository = resortRepository;
        this.passRepository = passRepository;
        this.paymentService = paymentService;
        this.geometryMapper = geometryMapper;
        this.clock = clock;
    }

    /**
     * Impianti attorno a un punto, dal più vicino.
     *
     * @param lon          longitudine del centro
     * @param lat          latitudine del centro
     * @param radiusMeters raggio in metri, al massimo 50 km
     * @param limit        numero massimo di risultati, al massimo 50
     * @return gli impianti trovati
     */
    @Transactional(readOnly = true)
    public List<SkiResortView> findNearby(double lon, double lat, double radiusMeters, int limit) {
        return resortRepository.findNearby(lon, lat, Math.min(radiusMeters, MAX_SEARCH_RADIUS_METERS),
                Math.max(1, Math.min(limit, 50))).stream().map(this::view).toList();
    }

    /**
     * @param id impianto
     * @return l'impianto con lo stato di oggi
     * @throws ResourceNotFoundException se non esiste
     */
    @Transactional(readOnly = true)
    public SkiResortView get(UUID id) {
        return view(load(id));
    }

    /**
     * Per ogni giorno dice se l'impianto è aperto e quanti skipass restano; il totale è quello di una prenotazione fatta
     * adesso per tutto l'intervallo.
     *
     * @param id     impianto
     * @param from   primo giorno, da oggi
     * @param to     ultimo giorno, compreso
     * @param skiers sciatori su cui calcolare il totale
     * @return la disponibilità, in ordine di data
     * @throws BusinessRuleViolationException se l'intervallo non è valido
     * @throws ResourceNotFoundException      se l'impianto non esiste
     */
    @Transactional(readOnly = true)
    public SkiPassAvailabilityView availability(UUID id, LocalDate from, LocalDate to, int skiers) {
        LocalDate today = today();
        long days = ChronoUnit.DAYS.between(from, to) + 1;
        if (from.isBefore(today) || from.isAfter(today.plusDays(MAX_DAYS_AHEAD)) || days < 1 || days > MAX_AVAILABILITY_DAYS) {
            throw new BusinessRuleViolationException("The range must start from today, within " + MAX_DAYS_AHEAD
                    + " days, and cover from 1 to " + MAX_AVAILABILITY_DAYS + " days");
        }
        if (skiers < 1 || skiers > SkiPassBooking.MAX_SKIERS) {
            throw new BusinessRuleViolationException("Skiers must be between 1 and " + SkiPassBooking.MAX_SKIERS);
        }
        SkiResort resort = load(id);
        int capacity = resort.getDailyCapacity() == null ? 0 : resort.getDailyCapacity();
        List<Integer> sold = passRepository.skiersPerDay(id, from, to);
        List<SkiDayView> dayViews = IntStream.range(0, sold.size()).mapToObj(i -> {
            LocalDate day = from.plusDays(i);
            return new SkiDayView(day, resort.statusOn(day).isOpen(), Math.max(0, capacity - sold.get(i)));
        }).toList();
        return new SkiPassAvailabilityView(id, from, to, skiers, dayViews, resort.totalPriceCents(days, skiers));
    }

    /**
     * Sostituisce stagione, prezzo e capienza. Gli skipass venduti restano: conservano il prezzo di allora e, se cadono
     * fuori dalla nuova stagione, chi li ha può annullarli.
     *
     * @param actorId         utente che chiede la modifica
     * @param actorIsAdmin    se è un amministratore
     * @param id              impianto
     * @param expectedVersion versione letta dal client
     * @param settings        nuovi valori
     * @return l'impianto aggiornato
     * @throws CapacityExceededException se la capienza è sotto gli skipass venduti in un giorno
     */
    @Transactional
    @PreAuthorize("hasRole('PARK_MANAGER')")
    public SkiResortView updateSettings(UUID actorId, boolean actorIsAdmin, UUID id, long expectedVersion, SkiResortSettings settings) {
        SkiResort resort = loadForUpdate(actorId, actorIsAdmin, id, expectedVersion);
        resort.configure(settings.seasonStart(), settings.seasonEnd(), settings.pricePerDayCents(), settings.dailyCapacity());
        // Sotto il lock: nessuno skipass può essere venduto tra il controllo e la modifica.
        if (settings.dailyCapacity() != null) {
            LocalDate today = today();
            passRepository.lastActiveDay(id).filter(last -> !last.isBefore(today)).ifPresent(last -> {
                int sold = Collections.max(passRepository.skiersPerDay(id, today, last));
                if (settings.dailyCapacity() < sold) {
                    throw CapacityExceededException.belowSoldSkiPasses(id, settings.dailyCapacity(), sold);
                }
            });
        }
        return flushAndView(resort);
    }

    /**
     * Apre o chiude l'impianto fino a un giorno, o torna alla stagione. Chiudere è sempre permesso, anche con skipass
     * venduti: chi li ha può annullarli, e se li ha pagati online viene rimborsato.
     *
     * @param actorId         utente che chiede la modifica
     * @param actorIsAdmin    se è un amministratore
     * @param id              impianto
     * @param expectedVersion versione letta dal client
     * @param status          {@code OPEN}, {@code CLOSED} o {@code null} per togliere la decisione
     * @param until           ultimo giorno, compreso
     * @return l'impianto aggiornato
     */
    @Transactional
    @PreAuthorize("hasRole('PARK_MANAGER')")
    public SkiResortView setOverride(UUID actorId, boolean actorIsAdmin, UUID id, long expectedVersion, SkiResortStatus status, LocalDate until) {
        SkiResort resort = loadForUpdate(actorId, actorIsAdmin, id, expectedVersion);
        resort.override(status, until, today());
        return flushAndView(resort);
    }

    /** Il ruolo non basta: serve essere il gestore di questo impianto o un ADMIN (403, l'impianto è pubblico). */
    private SkiResort loadForUpdate(UUID actorId, boolean actorIsAdmin, UUID id, long expectedVersion) {
        SkiResort resort = resortRepository.findByIdForUpdate(id).orElseThrow(() -> new ResourceNotFoundException("SkiResort", id));
        if (!actorIsAdmin && !resort.isManagedBy(actorId)) {
            throw new AccessDeniedException("Only the resort manager can change it");
        }
        if (resort.getVersion() != expectedVersion) {
            throw new OptimisticConflictException("SkiResort", id, expectedVersion, resort.getVersion());
        }
        return resort;
    }

    private SkiResort load(UUID id) {
        return resortRepository.findById(id).orElseThrow(() -> new ResourceNotFoundException("SkiResort", id));
    }

    /** La versione aumenta solo al flush, che deve precedere la vista. */
    private SkiResortView flushAndView(SkiResort resort) {
        return view(resortRepository.saveAndFlush(resort));
    }

    private SkiResortView view(SkiResort resort) {
        return SkiResortView.from(resort, today(), paymentService.isPayable(resort.getPricePerDayCents()), geometryMapper);
    }

    private LocalDate today() {
        return LocalDate.now(clock.withZone(SkiResort.ZONE));
    }
}
