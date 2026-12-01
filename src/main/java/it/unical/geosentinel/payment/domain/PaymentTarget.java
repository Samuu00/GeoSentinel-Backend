// Riferimento alla prenotazione pagata: tipo e id, senza dipendere dalla feature che la possiede.
package it.unical.geosentinel.payment.domain;

import java.util.Objects;
import java.util.UUID;

/**
 * Prenotazione a cui si riferisce un pagamento.
 *
 * @param type tipo di prenotazione
 * @param id   id della prenotazione
 */
public record PaymentTarget(PaymentTargetType type, UUID id) {
    /** Rifiuta un riferimento incompleto. */
    public PaymentTarget {
        Objects.requireNonNull(type, "type cannot be null");
        Objects.requireNonNull(id, "id cannot be null");
    }

    /**
     * @param bookingId prenotazione di un rifugio
     * @return il riferimento
     */
    public static PaymentTarget refugeBooking(UUID bookingId) {
        return new PaymentTarget(PaymentTargetType.REFUGE_BOOKING, bookingId);
    }

    /**
     * @param bookingId skipass prenotato
     * @return il riferimento
     */
    public static PaymentTarget skiPass(UUID bookingId) {
        return new PaymentTarget(PaymentTargetType.SKI_PASS_BOOKING, bookingId);
    }
}
