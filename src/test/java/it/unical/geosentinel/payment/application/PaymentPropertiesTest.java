// Test unitario di PaymentProperties: con i pagamenti accesi si accettano solo chiavi di test, così nessuno
// incassa soldi veri per sbaglio, e la chiave non compare mai nel testo dell'oggetto.
package it.unical.geosentinel.payment.application;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Verifica il controllo della chiave all'avvio.
 */
class PaymentPropertiesTest {

    /** Accesi senza chiave, o con una chiave vera o pubblica, l'avvio si ferma e il messaggio non la contiene. */
    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "sk_live_x", "pk_test_x", "altro"})
    void enabledRequiresATestKey(String key) {
        assertThatThrownBy(() -> new PaymentProperties(true, key))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageNotContaining("live_x");
    }

    /** Una chiave di test va bene; spenti, la chiave può mancare. */
    @Test
    void testKeysAndDisabledPaymentsAreAccepted() {
        assertThatCode(() -> new PaymentProperties(true, "rk_test_x")).doesNotThrowAnyException();
        assertThatCode(() -> new PaymentProperties(false, null)).doesNotThrowAnyException();
        assertThatCode(() -> new PaymentProperties(false, "")).doesNotThrowAnyException();
        // Una chiave vera si rifiuta anche a pagamenti spenti: servirebbe a chiudere e rimborsare.
        assertThatThrownBy(() -> new PaymentProperties(false, "sk_live_x")).isInstanceOf(IllegalStateException.class);
        assertThat(new PaymentProperties(true, "sk_test_x").toString()).doesNotContain("sk_test_x");
    }
}
