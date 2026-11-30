// Enum di ciò che si può pagare. Lo schema ammette già SKI_PASS_BOOKING, che si aggiunge qui con M12.
package it.unical.geosentinel.payment.domain;

/**
 * Tipo di prenotazione pagata.
 */
public enum PaymentTargetType {
    /** Prenotazione di un rifugio. */
    REFUGE_BOOKING
}
