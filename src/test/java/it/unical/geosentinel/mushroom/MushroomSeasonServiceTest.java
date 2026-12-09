// Test della stagione dei funghi: mesi a cavallo d'anno, fascia di quota e giorno di default nel fuso di Roma.
package it.unical.geosentinel.mushroom;

import it.unical.geosentinel.mushroom.application.MushroomSeasonService;
import it.unical.geosentinel.mushroom.application.dto.MushroomViews.SpeciesView;
import it.unical.geosentinel.mushroom.domain.Edibility;
import it.unical.geosentinel.mushroom.domain.MushroomSpecies;
import it.unical.geosentinel.mushroom.infrastructure.persistence.MushroomSpeciesRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Verifica il filtro "in stagione" con un catalogo finto.
 */
class MushroomSeasonServiceTest {
    /** Settembre → gennaio, a cavallo d'anno, senza quota. */
    private final MushroomSpecies winter = species("winter", 9, 1, null, null);
    /** Maggio → novembre, tra 500 e 1500 m. */
    private final MushroomSpecies summer = species("summer", 5, 11, 500, 1500);
    /** Solo luglio, almeno 1000 m. */
    private final MushroomSpecies july = species("july", 7, 7, 1000, null);

    private MushroomSpeciesRepository repository;

    @BeforeEach
    void setUp() {
        repository = mock(MushroomSpeciesRepository.class);
        when(repository.findAllByInCatalogueTrueOrderByScientificNameAsc()).thenReturn(List.of(winter, summer, july));
    }

    @Test
    void seasonAcrossTheNewYear() {
        MushroomSeasonService service = service(Instant.parse("2026-06-01T10:00:00Z"));
        assertThat(codes(service.inSeason(LocalDate.of(2026, 12, 15), null))).containsExactly("winter");
        assertThat(codes(service.inSeason(LocalDate.of(2027, 1, 31), null))).containsExactly("winter");
        assertThat(codes(service.inSeason(LocalDate.of(2027, 2, 1), null))).isEmpty();
        assertThat(codes(service.inSeason(LocalDate.of(2026, 9, 1), null))).containsExactly("winter", "summer");
    }

    @Test
    void altitudeOutsideTheBandIsExcluded() {
        MushroomSeasonService service = service(Instant.parse("2026-06-01T10:00:00Z"));
        LocalDate july15 = LocalDate.of(2026, 7, 15);
        assertThat(codes(service.inSeason(july15, 400))).isEmpty();
        assertThat(codes(service.inSeason(july15, 500))).containsExactly("summer");
        assertThat(codes(service.inSeason(july15, 1200))).containsExactly("summer", "july");
        assertThat(codes(service.inSeason(july15, 1501))).containsExactly("july");
        // Una specie senza fascia vale a ogni quota
        assertThat(codes(service.inSeason(LocalDate.of(2026, 10, 1), 3000))).containsExactly("winter");
    }

    @Test
    void missingAltitudeIsIgnored() {
        MushroomSeasonService service = service(Instant.parse("2026-06-01T10:00:00Z"));
        assertThat(codes(service.inSeason(LocalDate.of(2026, 7, 15), null))).containsExactly("summer", "july");
    }

    /** Il 31/08 alle 22:30 UTC a Roma è già il 1° settembre: senza data vale il giorno di Roma (UTC direbbe agosto). */
    @Test
    void defaultDayIsTodayInRome() {
        MushroomSeasonService service = service(Instant.parse("2026-08-31T22:30:00Z"));
        assertThat(codes(service.inSeason(null, null))).containsExactly("winter", "summer");
    }

    private MushroomSeasonService service(Instant now) {
        return new MushroomSeasonService(repository, Clock.fixed(now, ZoneOffset.UTC));
    }

    private static List<String> codes(List<SpeciesView> views) {
        return views.stream().map(SpeciesView::code).toList();
    }

    private static MushroomSpecies species(String code, int from, int to, Integer min, Integer max) {
        return new MushroomSpecies(code, code, code, Edibility.EDIBLE, from, to, min, max, null, List.of(), "test");
    }
}
