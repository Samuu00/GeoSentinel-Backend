// Enum dei provider di pagamento. Lo schema ammette già PAYPAL, che si aggiunge qui con il suo adattatore.
package it.unical.geosentinel.payment.domain;

/**
 * Provider con cui è stato avviato un pagamento.
 */
public enum PaymentProviderName {
    /** Stripe Checkout, solo in modalità di test. */
    STRIPE
}
