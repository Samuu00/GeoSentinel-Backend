// Proprietà dei pagamenti online, lette dal prefisso geosentinel.payments. Spenti di default.
package it.unical.geosentinel.payment.application;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Configurazione dei pagamenti. Si accettano solo chiavi di <b>test</b>, anche a pagamenti spenti: il progetto
 * è una tesi e una chiave {@code sk_live_} muoverebbe soldi veri, quindi l'avvio si ferma.
 *
 * @param enabled         {@code true} per far pagare online i rifugi con un prezzo
 * @param stripeSecretKey chiave segreta di Stripe, mai nei log
 */
@ConfigurationProperties("geosentinel.payments")
public record PaymentProperties(boolean enabled, String stripeSecretKey) {
    /** Ferma l'avvio se la chiave non è di test, o se manca con i pagamenti accesi. */
    public PaymentProperties {
        boolean missing = stripeSecretKey == null || stripeSecretKey.isBlank();
        boolean test = !missing && (stripeSecretKey.startsWith("sk_test_") || stripeSecretKey.startsWith("rk_test_"));
        if (missing ? enabled : !test) {
            throw new IllegalStateException("geosentinel.payments requires a Stripe TEST key (sk_test_ or rk_test_)");
        }
    }

    /** Non stampa la chiave. */
    @Override
    public String toString() {
        return "PaymentProperties[enabled=" + enabled + "]";
    }
}
