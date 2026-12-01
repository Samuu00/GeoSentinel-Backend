// Oggetti di trasferimento tra controller e service per impianti sciistici e skipass, senza entità né geometrie JTS.
package it.unical.geosentinel.ski.application.dto;

import it.unical.geosentinel.payment.application.dto.PaymentView;
import it.unical.geosentinel.payment.domain.PaymentMethod;
import it.unical.geosentinel.shared.web.geo.GeoJsonPolygon;
import it.unical.geosentinel.shared.web.geo.GeoPointDto;
import it.unical.geosentinel.shared.web.geo.GeometryMapper;
import it.unical.geosentinel.ski.domain.ResortStatus;
import it.unical.geosentinel.ski.domain.SkiPassBooking;
import it.unical.geosentinel.ski.domain.SkiPassStatus;
import it.unical.geosentinel.ski.domain.SkiResort;
import it.unical.geosentinel.ski.domain.SkiResortStatus;
import it.unical.geosentinel.ski.domain.StatusReason;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Contenitore dei record usati dai service della feature ski. I campi hanno lo stesso significato delle risposte REST
 * ({@code SkiDtos}).
 */
public class SkiViews {
    /** Impianto con lo stato di oggi. */
    public record SkiResortView(UUID id, String name, GeoPointDto location, GeoJsonPolygon area, Integer altitudeMinM,
                                Integer altitudeMaxM, Integer liftsCount, Integer pistesCount, String seasonStart,
                                String seasonEnd, SkiResortStatus status, StatusReason statusReason,
                                LocalDate overrideUntil, Integer pricePerDayCents, Integer dailyCapacity,
                                boolean onlinePayment, UUID managerId, long version) {
        /**
         * @param r             impianto
         * @param today         oggi
         * @param onlinePayment se lo skipass si paga online
         * @param geo           mapper delle geometrie
         * @return la vista
         */
        public static SkiResortView from(SkiResort r, LocalDate today, boolean onlinePayment, GeometryMapper geo) {
            ResortStatus status = r.statusOn(today);
            return new SkiResortView(r.getId(), r.getName(), geo.toDto(r.getLocation()), geo.toDto(r.getArea()),
                    r.getAltitudeMinM(), r.getAltitudeMaxM(), toInteger(r.getLiftsCount()), toInteger(r.getPistesCount()),
                    r.getSeasonStart(), r.getSeasonEnd(), status.status(), status.reason(),
                    // Una decisione scaduta non conta più, quindi non si mostra.
                    status.reason() == StatusReason.MANAGER ? r.getOverrideUntil() : null,
                    r.getPricePerDayCents(), r.getDailyCapacity(), onlinePayment, r.getManagerId(), r.getVersion());
        }

        private static Integer toInteger(Short value) { return value == null ? null : value.intValue(); }
    }

    /** Dati impostati dal gestore; {@code null} toglie il valore. */
    public record SkiResortSettings(String seasonStart, String seasonEnd, Integer pricePerDayCents, Integer dailyCapacity) {}

    /** Disponibilità di un giorno. */
    public record SkiDayView(LocalDate date, boolean open, int availablePasses) {}

    /** Disponibilità di un intervallo, estremi compresi. */
    public record SkiPassAvailabilityView(UUID resortId, LocalDate from, LocalDate to, int skiers, List<SkiDayView> days,
                                          Integer totalPriceCents) {}

    /** Dati di una prenotazione. */
    public record SkiPassCommand(UUID resortId, LocalDate firstDay, LocalDate lastDay, Integer skiers) {}

    /** Skipass prenotato. */
    public record SkiPassView(UUID id, UUID resortId, String resortName, LocalDate firstDay, LocalDate lastDay, int skiers,
                              SkiPassStatus status, boolean cancellable, Integer totalPriceCents, PaymentMethod paymentMethod,
                              String checkoutUrl, Instant paymentExpiresAt, boolean paidOnline) {
        /**
         * @param b       skipass
         * @param payment il suo pagamento, {@code null} se non si paga online
         * @param today   oggi
         * @return la vista
         */
        public static SkiPassView from(SkiPassBooking b, PaymentView payment, LocalDate today) {
            boolean awaiting = payment != null && b.getStatus() == SkiPassStatus.PENDING_PAYMENT;
            return new SkiPassView(b.getId(), b.getResort().getId(), b.getResort().getName(), b.getFirstDay(), b.getLastDay(),
                    b.getSkiers(), b.getStatus(), b.isCancellable(today), b.getTotalPriceCents(),
                    payment != null ? payment.method() : null,
                    awaiting ? payment.checkoutUrl() : null,
                    awaiting ? payment.expiresAt() : null,
                    payment != null && payment.paid());
        }
    }

    /** Esito di una prenotazione: {@code created} è {@code false} per un ritentativo con la stessa chiave. */
    public record SkiPassResult(SkiPassView pass, boolean created) {}
}
