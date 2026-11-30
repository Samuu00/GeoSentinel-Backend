// Eccezione lanciata quando il provider di pagamento non risponde (rete, timeout, 5xx o 429). La traduce
// GlobalExceptionHandler in 503 payment-unavailable con Retry-After.
package it.unical.geosentinel.shared.domain.exception;

/**
 * Indisponibilità temporanea del provider di pagamento: il client può ritentare.
 */
public class PaymentUnavailableException extends DomainException {
    /**
     * @param message descrizione interna (al client va un messaggio generico)
     * @param cause   errore originale del client HTTP, anche {@code null}
     */
    public PaymentUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }
}
