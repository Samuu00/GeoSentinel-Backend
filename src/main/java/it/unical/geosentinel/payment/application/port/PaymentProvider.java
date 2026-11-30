// Porta verso il sistema di pagamento esterno. L'implementazione è StripePaymentProvider; nei test è un finto.
package it.unical.geosentinel.payment.application.port;

import it.unical.geosentinel.payment.domain.PaymentMethod;

import java.time.Instant;
import java.util.UUID;

/**
 * Operazioni richieste al provider di pagamento. Nessuna va chiamata dentro una transazione: una risposta
 * lenta terrebbe occupati lock e connessioni del pool. Se il provider non risponde, ogni metodo lancia
 * {@code PaymentUnavailableException}.
 */
public interface PaymentProvider {
    /**
     * Sessione di pagamento.
     *
     * @param providerRef id della sessione
     * @param checkoutUrl pagina di pagamento da aprire nel browser
     */
    record CheckoutSession(String providerRef, String checkoutUrl) {}

    /** Stato di una sessione presso il provider. */
    enum ProviderStatus { OPEN, PAID, EXPIRED }

    /**
     * Crea la sessione. È idempotente per pagamento e tentativo: con gli stessi parametri restituisce la stessa
     * sessione. Con lo stesso tentativo i parametri devono essere identici, metodo compreso.
     *
     * @param paymentId   pagamento
     * @param attempt     numero della scelta corrente
     * @param method      metodo scelto, l'unico offerto nella pagina
     * @param amountCents importo
     * @param description testo mostrato nella pagina
     * @param expiresAt   scadenza della sessione
     */
    CheckoutSession createCheckout(UUID paymentId, int attempt, PaymentMethod method, int amountCents, String description,
                                   Instant expiresAt);

    /** Legge lo stato di una sessione. */
    ProviderStatus fetchStatus(String providerRef);

    /** Chiude una sessione; {@code PAID} se nel frattempo è stata pagata, {@code EXPIRED} se è chiusa. */
    ProviderStatus expire(String providerRef);

    /** Rimborsa per intero una sessione pagata. È idempotente: un pagamento già rimborsato non è un errore. */
    void refund(String providerRef, UUID paymentId);
}
