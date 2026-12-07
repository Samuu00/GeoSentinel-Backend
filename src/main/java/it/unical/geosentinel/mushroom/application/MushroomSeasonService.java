// Service del catalogo delle specie di funghi: elenco completo e specie in stagione in un giorno e a una quota.
package it.unical.geosentinel.mushroom.application;

import it.unical.geosentinel.mushroom.application.dto.MushroomViews.SpeciesView;
import it.unical.geosentinel.mushroom.infrastructure.persistence.MushroomSpeciesRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;

/**
 * Logica della stagione dei funghi. Il catalogo è piccolo e statico: si filtra in memoria.
 */
@Service
public class MushroomSeasonService {
    /** Fuso del giorno "di oggi", come per gli impianti sciistici. */
    public static final ZoneId ZONE = ZoneId.of("Europe/Rome");

    private final MushroomSpeciesRepository speciesRepository;
    private final Clock clock;

    public MushroomSeasonService(MushroomSpeciesRepository speciesRepository, Clock clock) {
        this.speciesRepository = speciesRepository;
        this.clock = clock;
    }

    /**
     * Specie in stagione in un giorno: il mese è dentro la stagione e, se la quota è nota, dentro la fascia.
     *
     * @param day       giorno; {@code null} = oggi in Europe/Rome
     * @param altitudeM quota in metri, {@code null} se non si conosce
     * @return le specie, in ordine di nome scientifico
     */
    @Transactional(readOnly = true)
    public List<SpeciesView> inSeason(LocalDate day, Integer altitudeM) {
        LocalDate date = day != null ? day : LocalDate.now(clock.withZone(ZONE));
        return speciesRepository.findAllByOrderByScientificNameAsc().stream()
                .filter(s -> s.isInSeason(date.getMonth(), altitudeM))
                .map(SpeciesView::from)
                .toList();
    }

    /** @return tutto il catalogo, in ordine di nome scientifico */
    @Transactional(readOnly = true)
    public List<SpeciesView> catalog() {
        return speciesRepository.findAllByOrderByScientificNameAsc().stream().map(SpeciesView::from).toList();
    }

    /**
     * @param name nome scientifico, senza distinzione tra maiuscole e minuscole
     * @return la specie, se è nel catalogo (serve al riconoscimento di M14)
     */
    @Transactional(readOnly = true)
    public Optional<SpeciesView> byScientificName(String name) {
        return speciesRepository.findByScientificNameIgnoreCase(name).map(SpeciesView::from);
    }

    /**
     * @param code codice della specie
     * @return {@code true} se la specie è nel catalogo
     */
    @Transactional(readOnly = true)
    public boolean exists(String code) {
        return speciesRepository.existsById(code);
    }
}
