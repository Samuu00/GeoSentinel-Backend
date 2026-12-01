// Vista di un pagamento per le feature che lo usano (refuge e ski).
package it.unical.geosentinel.payment.application.dto;

import it.unical.geosentinel.payment.domain.Payment;
import it.unical.geosentinel.payment.domain.PaymentMethod;
import it.unical.geosentinel.payment.domain.PaymentStatus;

import java.time.Instant;
import java.util.UUID;

/**
 * Stato di un pagamento.
 *
 * @param targetId    prenotazione pagata
 * @param status      stato
 * @param method      metodo scelto, {@code null} finché non si sceglie
 * @param checkoutUrl pagina di pagamento, solo se si può ancora pagare
 * @param expiresAt   scadenza
 * @param paid        {@code true} se è stato incassato, anche se poi rimborsato
 */
public record PaymentView(UUID targetId, PaymentStatus status, PaymentMethod method, String checkoutUrl, Instant expiresAt,
                          boolean paid) {
    /**
     * @param p pagamento
     * @return la vista
     */
    public static PaymentView from(Payment p) {
        return new PaymentView(p.getTargetId(), p.getStatus(), p.getMethod(),
                p.getStatus() == PaymentStatus.PENDING ? p.getCheckoutUrl() : null, p.getExpiresAt(), p.getPaidAt() != null);
    }
}
