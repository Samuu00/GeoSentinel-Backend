// Test unitario di StripePaymentProvider con Stripe simulato da MockRestServiceServer: controlla le richieste
// inviate (importo, scadenza, chiavi di idempotenza) e come si leggono risposte ed errori.
package it.unical.geosentinel.payment.infrastructure.stripe;

import it.unical.geosentinel.payment.application.PaymentProperties;
import it.unical.geosentinel.payment.application.port.PaymentProvider.ProviderStatus;
import it.unical.geosentinel.payment.domain.PaymentMethod;
import it.unical.geosentinel.shared.domain.exception.PaymentUnavailableException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.test.web.client.ResponseActions;
import org.springframework.test.web.client.response.DefaultResponseCreator;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/**
 * Verifica il contratto con l'API di Stripe Checkout.
 */
class StripePaymentProviderTest {
    private static final String SESSIONS = "https://api.stripe.com/v1/checkout/sessions";
    private static final UUID PAYMENT = UUID.randomUUID();

    private MockRestServiceServer server;
    private StripePaymentProvider provider;

    /** Collega il server simulato al client dell'adattatore. */
    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder();
        server = MockRestServiceServer.bindTo(builder).build();
        provider = new StripePaymentProvider(builder, new PaymentProperties(true, "sk_test_x"), JsonMapper.builder().build());
    }

    /** La creazione manda importo, valuta, scadenza, il solo metodo scelto, ritorno nell'app e la chiave con il tentativo. */
    @ParameterizedTest
    @CsvSource({"CARD,card", "PAYPAL,paypal"})
    void createSendsAmountExpiryMethodAndIdempotencyKey(PaymentMethod method, String stripeMethod) {
        expect(HttpMethod.POST, SESSIONS)
                .andExpect(header("Authorization", "Bearer sk_test_x"))
                .andExpect(header("Stripe-Version", "2024-06-20"))
                .andExpect(header("Idempotency-Key", "checkout-" + PAYMENT + "-3"))
                .andExpect(content().formDataContains(Map.of(
                        "mode", "payment",
                        "payment_method_types[0]", stripeMethod,
                        "line_items[0][price_data][currency]", "eur",
                        "line_items[0][price_data][unit_amount]", "21000",
                        "expires_at", "1800000000",
                        "client_reference_id", PAYMENT.toString(),
                        "success_url", "geosentinel://payments/return",
                        "cancel_url", "geosentinel://payments/return")))
                .andRespond(withSuccess("{\"id\":\"cs_1\",\"url\":\"https://checkout.stripe.com/c/pay/cs_1\"}", MediaType.APPLICATION_JSON));

        var session = provider.createCheckout(PAYMENT, 3, method, 21000, "Prenotazione Rifugio", Instant.ofEpochSecond(1_800_000_000));

        assertThat(session.providerRef()).isEqualTo("cs_1");
        assertThat(session.checkoutUrl()).isEqualTo("https://checkout.stripe.com/c/pay/cs_1");
        server.verify();
    }

    /** Conta payment_status: una sessione completata ma non pagata non è un incasso. */
    @Test
    void onlyPaidCountsAsPaid() {
        assertThat(statusOf("complete", "paid")).isEqualTo(ProviderStatus.PAID);
        assertThat(statusOf("complete", "unpaid")).isEqualTo(ProviderStatus.OPEN);
        assertThat(statusOf("open", "unpaid")).isEqualTo(ProviderStatus.OPEN);
        assertThat(statusOf("expired", "unpaid")).isEqualTo(ProviderStatus.EXPIRED);
    }

    /** Stripe rifiuta la chiusura di una sessione non aperta: allora si rilegge, e può risultare pagata. */
    @Test
    void expiringAPaidSessionReportsPaid() {
        expect(HttpMethod.POST, SESSIONS + "/cs_1/expire").andRespond(withStatus(HttpStatus.BAD_REQUEST)
                .contentType(MediaType.APPLICATION_JSON).body("{\"error\":{\"message\":\"not open\"}}"));
        expect(HttpMethod.GET, SESSIONS + "/cs_1").andRespond(session("complete", "paid"));

        assertThat(provider.expire("cs_1")).isEqualTo(ProviderStatus.PAID);
    }

    /** Il rimborso usa il payment_intent della sessione e una chiave diversa da quella della creazione. */
    @Test
    void refundUsesThePaymentIntentAndItsOwnKey() {
        expect(HttpMethod.GET, SESSIONS + "/cs_1").andRespond(session("complete", "paid"));
        expect(HttpMethod.POST, "https://api.stripe.com/v1/refunds")
                .andExpect(header("Idempotency-Key", "refund-" + PAYMENT))
                .andExpect(content().formDataContains(Map.of("payment_intent", "pi_1")))
                .andRespond(withSuccess("{\"id\":\"re_1\"}", MediaType.APPLICATION_JSON));

        provider.refund("cs_1", PAYMENT);
        server.verify();
    }

    /** Un pagamento già rimborsato non è un errore: dopo un giorno la chiave di idempotenza non vale più. */
    @Test
    void alreadyRefundedIsNotAnError() {
        expect(HttpMethod.GET, SESSIONS + "/cs_1").andRespond(session("complete", "paid"));
        expect(HttpMethod.POST, "https://api.stripe.com/v1/refunds").andRespond(withStatus(HttpStatus.BAD_REQUEST)
                .contentType(MediaType.APPLICATION_JSON).body("{\"error\":{\"code\":\"charge_already_refunded\"}}"));

        assertThatCode(() -> provider.refund("cs_1", PAYMENT)).doesNotThrowAnyException();
    }

    /** 5xx, 429 e 409 (stessa chiave in corso) sono temporanei. */
    @ParameterizedTest
    @ValueSource(ints = {500, 503, 429, 409})
    void temporaryErrorsMeanUnavailable(int status) {
        expect(HttpMethod.GET, SESSIONS + "/cs_1").andRespond(withStatus(HttpStatus.valueOf(status)));
        assertThatThrownBy(() -> provider.fetchStatus("cs_1")).isInstanceOf(PaymentUnavailableException.class);
    }

    /** Anche un errore di rete è temporaneo. */
    @Test
    void networkErrorMeansUnavailable() {
        expect(HttpMethod.GET, SESSIONS + "/cs_1").andRespond(withException(new IOException("reset")));
        assertThatThrownBy(() -> provider.fetchStatus("cs_1")).isInstanceOf(PaymentUnavailableException.class);
    }

    /** Una chiave sbagliata non è temporanea, e il messaggio non contiene il body di Stripe. */
    @Test
    void otherClientErrorsAreNotRetriedAndHideTheBody() {
        expect(HttpMethod.GET, SESSIONS + "/cs_1").andRespond(withStatus(HttpStatus.UNAUTHORIZED)
                .contentType(MediaType.APPLICATION_JSON).body("{\"error\":{\"message\":\"Invalid API Key: segreto\"}}"));
        assertThatThrownBy(() -> provider.fetchStatus("cs_1"))
                .isInstanceOf(IllegalStateException.class).hasMessageNotContaining("segreto").hasNoCause();
    }

    private ProviderStatus statusOf(String status, String paymentStatus) {
        server.reset();
        expect(HttpMethod.GET, SESSIONS + "/cs_1").andRespond(session(status, paymentStatus));
        return provider.fetchStatus("cs_1");
    }

    private ResponseActions expect(HttpMethod httpMethod, String url) {
        return server.expect(requestTo(url)).andExpect(method(httpMethod));
    }

    private static DefaultResponseCreator session(String status, String paymentStatus) {
        return withSuccess("{\"id\":\"cs_1\",\"status\":\"%s\",\"payment_status\":\"%s\",\"payment_intent\":\"pi_1\"}"
                .formatted(status, paymentStatus), MediaType.APPLICATION_JSON);
    }
}
