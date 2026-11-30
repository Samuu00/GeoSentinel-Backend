// Eccezione lanciata quando non si può più pagare una prenotazione. La traduce GlobalExceptionHandler in 409
// payment-expired.
package it.unical.geosentinel.shared.domain.exception;

/**
 * Il tempo per pagare è scaduto: serve una prenotazione nuova.
 */
public class PaymentExpiredException extends DomainException {
    /** Costruisce l'eccezione con il messaggio per il client. */
    public PaymentExpiredException() {
        super("The time to pay for this booking has expired");
    }
}
