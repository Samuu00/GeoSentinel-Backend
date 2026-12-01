// Test di integrazione del pagamento online degli skipass, con un provider finto. La logica dei pagamenti è già coperta
// da BookingPaymentIT: qui si verifica che lo skipass segua il suo pagamento.
package it.unical.geosentinel.ski;

import it.unical.geosentinel.identity.domain.Role;
import it.unical.geosentinel.identity.domain.User;
import it.unical.geosentinel.payment.application.PaymentReconciliationJob;
import it.unical.geosentinel.payment.application.port.PaymentProvider;
import it.unical.geosentinel.payment.application.port.PaymentProvider.CheckoutSession;
import it.unical.geosentinel.payment.application.port.PaymentProvider.ProviderStatus;
import it.unical.geosentinel.payment.domain.PaymentMethod;
import it.unical.geosentinel.shared.domain.exception.PaymentUnavailableException;
import it.unical.geosentinel.ski.domain.SkiResort;
import it.unical.geosentinel.support.AbstractIntegrationTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import tools.jackson.databind.JsonNode;

import java.time.LocalDate;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * Verifica conferma, scadenza, rimborso e cancellazione dell'account per gli skipass pagati online.
 */
@TestPropertySource(properties = {"geosentinel.payments.enabled=true", "geosentinel.payments.stripe-secret-key=sk_test_x"})
class SkiPassPaymentIT extends AbstractIntegrationTest {
    @MockitoBean
    private PaymentProvider provider;
    @Autowired
    private PaymentReconciliationJob job;

    private final LocalDate today = LocalDate.now(SkiResort.ZONE);
    private final LocalDate day = today.plusDays(10);
    private UUID resortId;
    private User hiker;
    private String token;

    @BeforeEach
    void setUp() {
        resortId = insertSkiResort(createUser(Role.PARK_MANAGER).getId(), 10, 2000);
        hiker = createUser(Role.HIKER);
        token = tokenFor(hiker);
        doReturn(new CheckoutSession("cs_ski", "https://checkout.stripe.com/cs_ski")).when(provider)
                .createCheckout(any(), anyInt(), any(), anyInt(), anyString(), any());
        remote(ProviderStatus.OPEN);
        doReturn(ProviderStatus.EXPIRED).when(provider).expire(anyString());
    }

    /** In attesa occupa i posti; pagato e sincronizzato è confermato. */
    @Test
    void paidPassIsConfirmed() {
        assertThat(json(call(HttpMethod.GET, "/api/v1/ski-resorts/" + resortId, null, null).body()).get("onlinePayment").asBoolean()).isTrue();
        JsonNode pass = book(day, 10);
        assertThat(pass.get("status").asString()).isEqualTo("PENDING_PAYMENT");
        assertThat(pass.get("checkoutUrl").isNull()).isTrue();
        assertThat(pass.get("paymentExpiresAt").isNull()).isFalse();
        // I posti in attesa di pagamento non si rivendono.
        assertThat(bookStatus(obtainToken(Role.HIKER), day, 1)).isEqualTo(409);

        JsonNode started = checkout(pass);
        assertThat(started.get("checkoutUrl").asString()).startsWith("https://checkout.stripe.com/");
        verify(provider).createCheckout(any(), eq(1), eq(PaymentMethod.CARD), eq(20_000), eq("Skipass Impianto Test"), any());
        assertThat(sync(pass).get("status").asString()).isEqualTo("PENDING_PAYMENT");
        remote(ProviderStatus.PAID);
        JsonNode paid = sync(pass);
        assertThat(paid.get("status").asString()).isEqualTo("CONFIRMED");
        assertThat(paid.get("paidOnline").asBoolean()).isTrue();
        assertThat(paid.get("checkoutUrl").isNull()).isTrue();
    }

    /** Scaduto senza pagare: il job lo annulla e i posti tornano liberi. */
    @Test
    void expiredPassIsCancelled() {
        JsonNode pass = book(day, 10);
        checkout(pass);
        jdbcTemplate.update("UPDATE payments SET expires_at = now() - interval '1 minute'");
        job.reconcileOpenPayments();
        assertThat(status(pass)).isEqualTo("CANCELLED");
        assertThat(bookStatus(obtainToken(Role.HIKER), day, 1)).isEqualTo(201);
    }

    /** Annullare uno skipass pagato lo rimborsa; con il provider giù resta confermato e si ritenta. */
    @Test
    void cancellingAPaidPassRefundsIt() {
        JsonNode pass = pay(day);
        doThrow(new PaymentUnavailableException("down", null)).when(provider).refund(anyString(), any());
        assertThat(cancel(pass)).isEqualTo(503);
        assertThat(status(pass)).isEqualTo("CONFIRMED");
        doNothing().when(provider).refund(anyString(), any());
        assertThat(cancel(pass)).isEqualTo(204);
        assertThat(status(pass)).isEqualTo("CANCELLED");
        assertThat(jdbcTemplate.queryForObject("SELECT status FROM payments", String.class)).isEqualTo("REFUNDED");
    }

    /** Il primo giorno non si annulla più, quindi niente rimborso; se il gestore chiude sì. */
    @Test
    void firstDayIsRefundedOnlyIfClosed() {
        JsonNode pass = pay(today);
        assertThat(cancel(pass)).isEqualTo(422);
        verify(provider, never()).refund(anyString(), any());
        jdbcTemplate.update("UPDATE ski_resorts SET override_status = 'CLOSED', override_until = ?", today);
        assertThat(cancel(pass)).isEqualTo(204);
        verify(provider).refund(eq("cs_ski"), any());
    }

    /** Account cancellato: lo skipass pagato si annulla, si rimborsa e il pagamento perde l'utente. */
    @Test
    void deletingTheAccountRefunds() {
        JsonNode pass = pay(day);
        assertThat(call(HttpMethod.DELETE, "/api/v1/users/me", token, null).status()).isEqualTo(204);
        assertThat(jdbcTemplate.queryForObject("SELECT status FROM ski_pass_bookings", String.class)).isEqualTo("CANCELLED");
        assertThat(jdbcTemplate.queryForObject("SELECT user_id FROM payments", UUID.class)).isNull();
        job.reconcileOpenPayments();
        verify(provider).refund(eq("cs_ski"), any());
        assertThat(pass.get("id").asString()).isNotBlank();
    }

    private JsonNode pay(LocalDate first) {
        JsonNode pass = book(first, 1);
        checkout(pass);
        remote(ProviderStatus.PAID);
        assertThat(sync(pass).get("status").asString()).isEqualTo("CONFIRMED");
        doReturn(ProviderStatus.PAID).when(provider).expire(anyString());
        return pass;
    }

    private void remote(ProviderStatus status) {
        doReturn(status).when(provider).fetchStatus(anyString());
    }

    private HttpResult bookCall(String token, LocalDate first, int skiers) {
        return call(HttpMethod.POST, "/api/v1/ski-passes", token,
                "{\"resortId\":\"%s\",\"firstDay\":\"%s\",\"lastDay\":\"%s\",\"skiers\":%d}".formatted(resortId, first, first, skiers),
                Map.of("Idempotency-Key", UUID.randomUUID().toString()));
    }

    private JsonNode book(LocalDate first, int skiers) {
        HttpResult result = bookCall(token, first, skiers);
        assertThat(result.status()).isEqualTo(201);
        return json(result.body());
    }

    private int bookStatus(String token, LocalDate first, int skiers) {
        return bookCall(token, first, skiers).status();
    }

    private JsonNode checkout(JsonNode pass) {
        return json(call(HttpMethod.POST, path(pass) + "/payment/checkout", token, "{\"method\":\"CARD\"}").body());
    }

    private JsonNode sync(JsonNode pass) {
        return json(call(HttpMethod.POST, path(pass) + "/payment/sync", token, null).body());
    }

    private int cancel(JsonNode pass) {
        return call(HttpMethod.DELETE, path(pass), token, null).status();
    }

    private String status(JsonNode pass) {
        return json(call(HttpMethod.GET, path(pass), token, null).body()).get("status").asString();
    }

    private static String path(JsonNode pass) {
        return "/api/v1/ski-passes/" + pass.get("id").asString();
    }
}
