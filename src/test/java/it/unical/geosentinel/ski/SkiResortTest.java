// Unit test delle regole di impianti e skipass: stagione, decisione del gestore, limiti e annullamento. Senza Spring.
package it.unical.geosentinel.ski;

import it.unical.geosentinel.shared.domain.exception.BusinessRuleViolationException;
import it.unical.geosentinel.shared.web.geo.GeoJsonPolygon;
import it.unical.geosentinel.ski.domain.ResortStatus;
import it.unical.geosentinel.ski.domain.SkiPassBooking;
import it.unical.geosentinel.ski.domain.SkiResort;
import it.unical.geosentinel.ski.domain.SkiResortStatus;
import it.unical.geosentinel.ski.domain.StatusReason;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Verifica lo stato calcolato e le invarianti del dominio.
 */
class SkiResortTest {
    private static final LocalDate TODAY = LocalDate.of(2026, 12, 10);

    /** Impianto senza impostazioni. */
    private final SkiResort resort = new SkiResort() {};

    /** Estremi compresi, anche a cavallo d'anno e per il 29 febbraio. */
    @ParameterizedTest
    @CsvSource({
            "12-01, 03-31, 2027-01-01, OPEN", "12-01, 03-31, 2026-12-01, OPEN", "12-01, 03-31, 2027-03-31, OPEN",
            "12-01, 03-31, 2027-04-01, CLOSED", "12-01, 03-31, 2026-11-30, CLOSED", "12-01, 03-31, 2027-07-01, CLOSED",
            "06-01, 09-15, 2027-07-01, OPEN", "06-01, 09-15, 2027-01-01, CLOSED", "01-10, 01-10, 2027-01-10, OPEN",
            "12-01, 02-29, 2027-02-28, OPEN", "12-01, 02-29, 2027-03-01, CLOSED", "12-01, 02-29, 2028-02-29, OPEN"
    })
    void seasonDecidesTheStatus(String start, String end, LocalDate day, SkiResortStatus expected) {
        resort.configure(start, end, null, null);
        assertThat(resort.statusOn(day)).isEqualTo(new ResortStatus(expected, StatusReason.SEASON));
    }

    /** Senza stagione lo stato non si conosce e non è aperto. */
    @Test
    void withoutSeasonIsUnknown() {
        ResortStatus status = resort.statusOn(TODAY);
        assertThat(status).isEqualTo(new ResortStatus(SkiResortStatus.UNKNOWN, StatusReason.NOT_CONFIGURED));
        assertThat(status.isOpen()).isFalse();
    }

    /** La decisione del gestore vale fino all'ultimo giorno compreso, poi torna la stagione. */
    @Test
    void overrideWinsUntilItExpires() {
        resort.configure("12-01", "03-31", null, null);
        resort.override(SkiResortStatus.CLOSED, TODAY.plusDays(2), TODAY);
        assertThat(resort.statusOn(TODAY.plusDays(2))).isEqualTo(new ResortStatus(SkiResortStatus.CLOSED, StatusReason.MANAGER));
        assertThat(resort.statusOn(TODAY.plusDays(3))).isEqualTo(new ResortStatus(SkiResortStatus.OPEN, StatusReason.SEASON));
        resort.override(null, null, TODAY);
        assertThat(resort.statusOn(TODAY).isOpen()).isTrue();
    }

    /** Decisioni non valide. */
    @Test
    void invalidOverridesAreRejected() {
        assertThatThrownBy(() -> resort.override(SkiResortStatus.UNKNOWN, TODAY, TODAY)).isInstanceOf(BusinessRuleViolationException.class);
        assertThatThrownBy(() -> resort.override(SkiResortStatus.OPEN, null, TODAY)).isInstanceOf(BusinessRuleViolationException.class);
        assertThatThrownBy(() -> resort.override(null, TODAY, TODAY)).isInstanceOf(BusinessRuleViolationException.class);
        assertThatThrownBy(() -> resort.override(SkiResortStatus.OPEN, TODAY.minusDays(1), TODAY)).isInstanceOf(BusinessRuleViolationException.class);
        assertThatThrownBy(() -> resort.override(SkiResortStatus.OPEN, TODAY.plusDays(366), TODAY)).isInstanceOf(BusinessRuleViolationException.class);
    }

    /** Impostazioni non valide, comprese date che la regex accetterebbe. */
    @Test
    void invalidSettingsAreRejected() {
        assertThatThrownBy(() -> resort.configure("02-31", "03-31", null, null)).isInstanceOf(BusinessRuleViolationException.class);
        assertThatThrownBy(() -> resort.configure("12-01", null, null, null)).isInstanceOf(BusinessRuleViolationException.class);
        assertThatThrownBy(() -> resort.configure(null, null, -1, null)).isInstanceOf(BusinessRuleViolationException.class);
        assertThatThrownBy(() -> resort.configure(null, null, null, 0)).isInstanceOf(BusinessRuleViolationException.class);
    }

    /** Da 1 a 7 giorni e da 1 a 10 sciatori; il totale è prezzo × giorni × sciatori. */
    @Test
    void passLimitsAndTotal() {
        resort.configure("12-01", "03-31", 3000, 100);
        assertThat(pass(TODAY, TODAY, 1).getTotalPriceCents()).isEqualTo(3000);
        assertThat(pass(TODAY, TODAY.plusDays(6), 10).getTotalPriceCents()).isEqualTo(210_000);
        assertThatThrownBy(() -> pass(TODAY, TODAY.plusDays(7), 1)).isInstanceOf(BusinessRuleViolationException.class);
        assertThatThrownBy(() -> pass(TODAY, TODAY.minusDays(1), 1)).isInstanceOf(BusinessRuleViolationException.class);
        assertThatThrownBy(() -> pass(TODAY, LocalDate.MAX, 1)).isInstanceOf(BusinessRuleViolationException.class);
        assertThatThrownBy(() -> pass(TODAY, TODAY, 11)).isInstanceOf(BusinessRuleViolationException.class);
        assertThatThrownBy(() -> pass(TODAY, TODAY, 0)).isInstanceOf(BusinessRuleViolationException.class);
    }

    /** Si annulla prima del primo giorno; il giorno stesso solo se l'impianto è chiuso; dopo mai. */
    @Test
    void cancellationRules() {
        resort.configure("12-01", "03-31", null, 100);
        SkiPassBooking pass = pass(TODAY, TODAY.plusDays(2), 1);
        assertThat(pass.isCancellable(TODAY.minusDays(1))).isTrue();
        assertThat(pass.isCancellable(TODAY)).isFalse();
        resort.override(SkiResortStatus.CLOSED, TODAY, TODAY);
        assertThat(pass.isCancellable(TODAY)).isTrue();
        assertThat(pass.isCancellable(TODAY.plusDays(1))).isFalse();
        pass.awaitPayment();
        assertThat(pass.isCancellable(TODAY.plusDays(1))).isTrue();
        pass.close();
        assertThat(pass.isCancellable(TODAY.minusDays(1))).isFalse();
    }

    /** Un anello aperto o troppo corto non è un poligono. */
    @Test
    void polygonRingsMustBeClosed() {
        List<Double> a = List.of(16.0, 39.0), b = List.of(16.1, 39.0), c = List.of(16.1, 39.1);
        assertThat(GeoJsonPolygon.of(List.of(a, b, c, a)).type()).isEqualTo("Polygon");
        assertThatThrownBy(() -> GeoJsonPolygon.of(List.of(a, b, c))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> GeoJsonPolygon.of(List.of(a, b, c, b))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new GeoJsonPolygon("Point", List.of(List.of(a, b, c, a)))).isInstanceOf(IllegalArgumentException.class);
    }

    private SkiPassBooking pass(LocalDate first, LocalDate last, int skiers) {
        return new SkiPassBooking(resort, UUID.randomUUID(), UUID.randomUUID(), first, last, skiers);
    }
}
