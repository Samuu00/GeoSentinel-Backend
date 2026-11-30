// Adattatore che implementa la porta PaymentProvider con l'API di Stripe Checkout, via HTTP e senza SDK: creazione,
// lettura e chiusura della sessione, e rimborso.
package it.unical.geosentinel.payment.infrastructure.stripe;

import it.unical.geosentinel.payment.application.PaymentProperties;
import it.unical.geosentinel.payment.application.port.PaymentProvider;
import it.unical.geosentinel.payment.domain.PaymentMethod;
import it.unical.geosentinel.shared.domain.exception.PaymentUnavailableException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.http.HttpClient;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Pagamenti con Stripe. Rete, timeout, 5xx, 409 (stessa chiave in corso) e 429 diventano
 * {@link PaymentUnavailableException}; gli altri 4xx sono un errore nostro o di configurazione (500). Nei
 * messaggi finiscono solo lo status e il codice dell'errore, mai il body né la chiave.
 */
@Component
public class StripePaymentProvider implements PaymentProvider {
    private static final String BASE_URL = "https://api.stripe.com";
    /** Versione dell'API fissata: senza, si userebbe quella predefinita dell'account. */
    private static final String API_VERSION = "2024-06-20";
    /** Ritorno nell'app. Non conferma niente: l'app chiede poi lo stato al backend. */
    private static final String RETURN_URL = "geosentinel://payments/return";

    private final RestClient client;
    private final JsonMapper jsonMapper;

    /** Costruttore usato da Spring. */
    @Autowired
    public StripePaymentProvider(PaymentProperties properties, JsonMapper jsonMapper) {
        this(RestClient.builder().requestFactory(requestFactory()), properties, jsonMapper);
    }

    /** Costruttore dei test: il builder arriva già collegato a MockRestServiceServer. */
    StripePaymentProvider(RestClient.Builder builder, PaymentProperties properties, JsonMapper jsonMapper) {
        this.jsonMapper = jsonMapper;
        String key = properties.stripeSecretKey() == null ? "" : properties.stripeSecretKey();
        this.client = builder.baseUrl(BASE_URL)
                .defaultHeader(HttpHeaders.AUTHORIZATION, "Bearer " + key)
                .defaultHeader("Stripe-Version", API_VERSION)
                .build();
    }

    /** Client del JDK: con httpclient5 nel classpath i 429 e 503 verrebbero ripetuti da soli. */
    private static JdkClientHttpRequestFactory requestFactory() {
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build());
        factory.setReadTimeout(Duration.ofSeconds(10));
        return factory;
    }

    @Override
    public CheckoutSession createCheckout(UUID paymentId, int attempt, PaymentMethod method, int amountCents, String description,
                                          Instant expiresAt) {
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("mode", "payment");
        // Solo il metodo scelto: altri possono confermare l'incasso giorni dopo.
        form.add("payment_method_types[0]", switch (method) {
            case CARD -> "card";
            case PAYPAL -> "paypal";
        });
        form.add("line_items[0][quantity]", "1");
        form.add("line_items[0][price_data][currency]", "eur");
        form.add("line_items[0][price_data][unit_amount]", String.valueOf(amountCents));
        form.add("line_items[0][price_data][product_data][name]", description);
        form.add("client_reference_id", paymentId.toString());
        form.add("expires_at", String.valueOf(expiresAt.getEpochSecond()));
        form.add("success_url", RETURN_URL);
        form.add("cancel_url", RETURN_URL);
        form.add("locale", "it");
        JsonNode session = call(() -> post("/v1/checkout/sessions", form, "checkout-" + paymentId + "-" + attempt));
        return new CheckoutSession(text(session, "id"), text(session, "url"));
    }

    @Override
    public ProviderStatus fetchStatus(String providerRef) {
        return statusOf(call(() -> get(providerRef)));
    }

    @Override
    public ProviderStatus expire(String providerRef) {
        try {
            return statusOf(call(() -> client.post().uri("/v1/checkout/sessions/{id}/expire", providerRef)
                    .retrieve().body(JsonNode.class)));
        } catch (RejectedByStripe e) {
            // Non è più aperta: pagata o già scaduta, lo dice la sessione.
            if (e.status == 400) {
                return fetchStatus(providerRef);
            }
            throw e;
        }
    }

    @Override
    public void refund(String providerRef, UUID paymentId) {
        String intent = text(call(() -> get(providerRef)), "payment_intent");
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("payment_intent", intent);
        try {
            // Chiave diversa da quella della sessione: la stessa con altri parametri sarebbe un errore.
            call(() -> post("/v1/refunds", form, "refund-" + paymentId));
        } catch (RejectedByStripe e) {
            // Le chiavi di idempotenza durano circa un giorno: dopo, un ritentativo trova il rimborso già fatto.
            if (!"charge_already_refunded".equals(e.code)) {
                throw e;
            }
        }
    }

    private JsonNode get(String providerRef) {
        return client.get().uri("/v1/checkout/sessions/{id}", providerRef).retrieve().body(JsonNode.class);
    }

    private JsonNode post(String path, MultiValueMap<String, String> form, String idempotencyKey) {
        return client.post().uri(path)
                .header("Idempotency-Key", idempotencyKey)
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .body(form)
                .retrieve().body(JsonNode.class);
    }

    /** Esegue una chiamata traducendo gli errori. Quelli con una risposta non si concatenano: contengono il body. */
    private JsonNode call(Supplier<JsonNode> request) {
        JsonNode body;
        try {
            body = request.get();
        } catch (RestClientResponseException e) {
            HttpStatusCode status = e.getStatusCode();
            if (status.is5xxServerError() || status.value() == 429 || status.value() == 409) {
                throw new PaymentUnavailableException("Stripe answered " + status.value(), null);
            }
            throw new RejectedByStripe(status.value(), errorCode(e));
        } catch (ResourceAccessException e) {
            throw new PaymentUnavailableException("Stripe unreachable", e);
        } catch (RestClientException e) {
            throw new PaymentUnavailableException("Unreadable answer from Stripe", null);
        }
        if (body == null) {
            throw new PaymentUnavailableException("Empty answer from Stripe", null);
        }
        return body;
    }

    private String errorCode(RestClientResponseException e) {
        try {
            return jsonMapper.readTree(e.getResponseBodyAsString()).path("error").path("code").asString("");
        } catch (JacksonException notJson) {
            return "";
        }
    }

    /** PAID solo se i soldi sono arrivati: una sessione completata non basta. */
    private static ProviderStatus statusOf(JsonNode session) {
        if ("paid".equals(session.path("payment_status").asString(""))) {
            return ProviderStatus.PAID;
        }
        return "expired".equals(session.path("status").asString("")) ? ProviderStatus.EXPIRED : ProviderStatus.OPEN;
    }

    private static String text(JsonNode node, String field) {
        String value = node.path(field).asString("");
        if (value.isEmpty()) {
            throw new PaymentUnavailableException("Stripe answer without " + field, null);
        }
        return value;
    }

    /** Richiesta rifiutata da Stripe con un 4xx. */
    static class RejectedByStripe extends IllegalStateException {
        private final int status;
        private final String code;

        RejectedByStripe(int status, String code) {
            super("Stripe rejected the request: " + status + " " + code);
            this.status = status;
            this.code = code;
        }
    }
}
