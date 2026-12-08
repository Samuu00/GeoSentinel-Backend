// Service dei posti dei funghi: creazione con limite giornaliero, lettura secondo la visibilità, cambio di visibilità,
// cancellazione e oscuramento da parte del gestore del parco.
package it.unical.geosentinel.mushroom.application;

import it.unical.geosentinel.mushroom.application.dto.MushroomViews.CreateSpotCommand;
import it.unical.geosentinel.mushroom.application.dto.MushroomViews.SpotView;
import it.unical.geosentinel.mushroom.domain.MushroomSpot;
import it.unical.geosentinel.mushroom.domain.MushroomSpotDeletedEvent;
import it.unical.geosentinel.mushroom.domain.MushroomSpotRestrictedEvent;
import it.unical.geosentinel.mushroom.domain.SpotVisibility;
import it.unical.geosentinel.mushroom.infrastructure.persistence.MushroomSpotRepository;
import it.unical.geosentinel.shared.domain.exception.BusinessRuleViolationException;
import it.unical.geosentinel.shared.domain.exception.RateLimitExceededException;
import it.unical.geosentinel.shared.domain.exception.ResourceNotFoundException;
import it.unical.geosentinel.shared.web.geo.GeometryMapper;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Logica dei posti. Un posto che l'utente non può vedere risponde 404 come uno inesistente, così non se ne rivela
 * l'esistenza; {@code reporterId} non esce mai dal service.
 */
@Service
public class MushroomSpotService {
    /** Posti che un utente può creare in un giorno (Europe/Rome). */
    static final int MAX_SPOTS_PER_DAY = 30;
    /** Raggio massimo della ricerca, come per le altre ricerche vicine. */
    static final double MAX_RADIUS_METERS = 50_000;
    /** Numero massimo di risultati della ricerca vicina. */
    static final int MAX_RESULTS = 50;
    /** Data di ritrovamento più vecchia accettata: prima, una data assurda farebbe fallire PostgreSQL (500). */
    static final LocalDate MIN_FOUND_ON = LocalDate.of(2000, 1, 1);

    private final MushroomSpotRepository spotRepository;
    private final MushroomSeasonService seasonService;
    private final GeometryMapper geometryMapper;
    private final Clock clock;
    private final ApplicationEventPublisher events;

    public MushroomSpotService(MushroomSpotRepository spotRepository, MushroomSeasonService seasonService,
                               GeometryMapper geometryMapper, Clock clock, ApplicationEventPublisher events) {
        this.spotRepository = spotRepository;
        this.seasonService = seasonService;
        this.geometryMapper = geometryMapper;
        this.clock = clock;
        this.events = events;
    }

    /**
     * Crea un posto. Si contano le creazioni del giorno (Europe/Rome) in {@code mushroom_spot_daily_counts}, non le
     * righe vive: cancellare un posto non ne libera uno. Oltre {@link #MAX_SPOTS_PER_DAY} si risponde 429 con l'attesa
     * fino alla mezzanotte di Roma, e il rollback annulla anche l'incremento.
     *
     * @param userId utente autenticato
     * @param cmd    dati del posto
     * @return il posto creato
     * @throws RateLimitExceededException     se l'utente ha già creato il massimo dei posti di oggi
     * @throws BusinessRuleViolationException se la data è nel futuro o troppo vecchia, o la specie non è nel catalogo
     */
    @Transactional
    @PreAuthorize("hasRole('HIKER')")
    public SpotView create(UUID userId, CreateSpotCommand cmd) {
        Instant now = clock.instant();
        LocalDate today = LocalDate.ofInstant(now, MushroomSeasonService.ZONE);
        if (cmd.foundOn().isAfter(today)) {
            throw new BusinessRuleViolationException("The finding date cannot be in the future");
        }
        if (cmd.foundOn().isBefore(MIN_FOUND_ON)) {
            throw new BusinessRuleViolationException("The finding date cannot be before " + MIN_FOUND_ON);
        }
        if (cmd.speciesCode() != null && !seasonService.exists(cmd.speciesCode())) {
            throw new BusinessRuleViolationException("Unknown mushroom species '" + cmd.speciesCode() + "'");
        }

        if (spotRepository.incrementDailyCount(userId, today) > MAX_SPOTS_PER_DAY) {
            Instant midnight = today.plusDays(1).atStartOfDay(MushroomSeasonService.ZONE).toInstant();
            throw new RateLimitExceededException(Duration.between(now, midnight));
        }

        String note = cmd.note() == null || cmd.note().isBlank() ? null : cmd.note().strip();
        MushroomSpot spot = new MushroomSpot(userId, cmd.location(), cmd.speciesCode(), cmd.foundOn(), note, cmd.visibility());
        return SpotView.from(spotRepository.save(spot), userId, geometryMapper);
    }

    /**
     * @param userId utente autenticato
     * @param spotId posto
     * @return il posto, se l'utente lo può vedere
     * @throws ResourceNotFoundException se non esiste o non è visibile all'utente
     */
    @Transactional(readOnly = true)
    public SpotView get(UUID userId, UUID spotId) {
        MushroomSpot spot = spotRepository.findById(spotId)
                .filter(s -> s.isVisibleTo(userId))
                .orElseThrow(() -> new ResourceNotFoundException("MushroomSpot", spotId));
        return SpotView.from(spot, userId, geometryMapper);
    }

    /**
     * Posti visibili all'utente attorno a un punto: i suoi più quelli pubblici e non nascosti degli altri.
     *
     * @param userId       utente autenticato
     * @param lon          longitudine del centro
     * @param lat          latitudine del centro
     * @param radiusMeters raggio in metri, al massimo {@link #MAX_RADIUS_METERS}
     * @param limit        numero massimo di risultati, al massimo {@link #MAX_RESULTS}
     * @return i posti, dal più vicino
     */
    @Transactional(readOnly = true)
    public List<SpotView> findNearby(UUID userId, double lon, double lat, double radiusMeters, int limit) {
        double radius = Math.min(radiusMeters, MAX_RADIUS_METERS);
        int boundedLimit = Math.max(1, Math.min(limit, MAX_RESULTS));
        return spotRepository.findVisibleNearby(userId, lon, lat, radius, boundedLimit).stream()
                .map(s -> SpotView.from(s, userId, geometryMapper))
                .toList();
    }

    /**
     * @param userId   utente autenticato
     * @param pageable paginazione e ordinamento
     * @return i posti dell'utente, anche quelli nascosti dal gestore
     */
    @Transactional(readOnly = true)
    public Page<SpotView> mine(UUID userId, Pageable pageable) {
        // Spareggio sull'id: con molti posti dello stesso giorno l'ordine per foundOn non è stabile tra le pagine
        Pageable stable = PageRequest.of(pageable.getPageNumber(), pageable.getPageSize(), pageable.getSort().and(Sort.by("id")));
        return spotRepository.findByReporterId(userId, stable).map(s -> SpotView.from(s, userId, geometryMapper));
    }

    /**
     * Cambia la visibilità di un proprio posto. Un posto nascosto dal gestore resta nascosto.
     *
     * @param userId     utente autenticato
     * @param spotId     posto
     * @param visibility nuova visibilità
     * @return il posto aggiornato
     * @throws ResourceNotFoundException se il posto non esiste o non è dell'utente
     */
    @Transactional
    public SpotView changeVisibility(UUID userId, UUID spotId, SpotVisibility visibility) {
        if (spotRepository.updateVisibility(spotId, userId, visibility, clock.instant()) == 0) {
            throw new ResourceNotFoundException("MushroomSpot", spotId);
        }
        // Gli altri non devono più poter scaricare le foto: media le sposta su chiavi nuove.
        if (visibility == SpotVisibility.PRIVATE) {
            events.publishEvent(new MushroomSpotRestrictedEvent(spotId));
        }
        return get(userId, spotId);
    }

    /**
     * Cancella un posto: il proprietario il suo, un ADMIN qualsiasi.
     *
     * @param userId  utente autenticato
     * @param isAdmin {@code true} se l'utente è un ADMIN
     * @param spotId  posto
     * @throws ResourceNotFoundException se il posto non esiste o non è dell'utente (e l'utente non è ADMIN)
     */
    @Transactional
    public void delete(UUID userId, boolean isAdmin, UUID spotId) {
        int deleted = isAdmin ? spotRepository.deleteAny(spotId) : spotRepository.deleteOwned(spotId, userId);
        if (deleted == 0) {
            throw new ResourceNotFoundException("MushroomSpot", spotId);
        }
        // Le foto del posto si cancellano nella stessa transazione (listener sincrono in media).
        events.publishEvent(new MushroomSpotDeletedEvent(spotId));
    }

    /**
     * Nasconde un posto pubblico, ad esempio in una zona dove la raccolta è vietata. Un posto privato risponde 404: il
     * gestore non deve sapere che esiste. Un posto già nascosto resta com'è.
     *
     * @param managerId gestore del parco
     * @param spotId    posto
     * @return il posto, visto dal gestore
     * @throws ResourceNotFoundException se il posto non esiste o è privato
     */
    @Transactional
    @PreAuthorize("hasRole('PARK_MANAGER')")
    public SpotView hide(UUID managerId, UUID spotId) {
        // UPDATE condizionale: se nello stesso istante il proprietario lo rende privato, non lo nasconde
        if (spotRepository.hideIfPublic(spotId, managerId, clock.instant()) > 0) {
            events.publishEvent(new MushroomSpotRestrictedEvent(spotId));
        }
        MushroomSpot spot = spotRepository.findById(spotId)
                .filter(s -> s.getVisibility() == SpotVisibility.PUBLIC)
                .orElseThrow(() -> new ResourceNotFoundException("MushroomSpot", spotId));
        return SpotView.from(spot, managerId, geometryMapper);
    }

    /**
     * Regola di visibilità del posto, usata anche per le sue foto: il proprietario sempre, gli altri solo se è
     * pubblico e non nascosto.
     *
     * @param userId utente che chiede, {@code null} se non autenticato
     * @param spotId posto
     * @return {@code true} se il posto esiste ed è visibile
     */
    @Transactional(readOnly = true)
    public boolean isVisibleTo(UUID userId, UUID spotId) {
        return userId != null && spotRepository.findById(spotId).filter(s -> s.isVisibleTo(userId)).isPresent();
    }

    /**
     * @param userId  utente che chiede
     * @param spotIds posti
     * @return quelli tra i posti che esistono e sono visibili all'utente in questo momento
     */
    @Transactional(readOnly = true)
    public Set<UUID> visibleIdsOf(UUID userId, Collection<UUID> spotIds) {
        return spotRepository.findAllById(spotIds).stream()
                .filter(s -> s.isVisibleTo(userId))
                .map(MushroomSpot::getId)
                .collect(Collectors.toSet());
    }

    /**
     * @param spotId posto
     * @return {@code true} se il posto esiste ed è pubblico e non nascosto: solo allora si mostrano i post degli altri
     */
    @Transactional(readOnly = true)
    public boolean isShared(UUID spotId) {
        return spotRepository.findById(spotId).filter(MushroomSpot::isShared).isPresent();
    }

    /**
     * Come {@link #isVisibleTo}, ma con il lock sulla riga del posto fino al commit: la cancellazione e il cambio di
     * visibilità del posto aspettano, così una foto confermata non sfugge né all'una né all'altro.
     *
     * @param userId utente che chiede
     * @param spotId posto
     * @return {@code true} se il posto esiste ed è visibile all'utente
     */
    @Transactional
    public boolean lockVisibleTo(UUID userId, UUID spotId) {
        return spotRepository.findByIdForUpdate(spotId).filter(s -> s.isVisibleTo(userId)).isPresent();
    }

    /**
     * @param userId utente
     * @param spotId posto
     * @return {@code true} se il posto esiste ed è dell'utente
     */
    @Transactional(readOnly = true)
    public boolean isOwnedBy(UUID userId, UUID spotId) {
        return spotRepository.findById(spotId).filter(s -> s.getReporterId().equals(userId)).isPresent();
    }

    /**
     * Cancella tutti i posti di un utente. Lo chiama la cancellazione dell'account, dentro la sua transazione.
     *
     * @param userId utente
     */
    @Transactional
    public void deleteAllOf(UUID userId) {
        spotRepository.deleteAllByReporter(userId);
        spotRepository.deleteDailyCountsOf(userId);
    }
}
