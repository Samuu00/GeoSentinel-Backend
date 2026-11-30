// Enum del metodo con cui l'utente paga, scelto nell'app prima di aprire la pagina di pagamento.
package it.unical.geosentinel.payment.domain;

/**
 * Metodo di pagamento. Entrambi passano da Stripe Checkout.
 */
public enum PaymentMethod {
    /** Carta. */
    CARD,
    /** PayPal. */
    PAYPAL
}
