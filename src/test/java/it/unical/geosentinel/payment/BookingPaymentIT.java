// Test di integrazione dei pagamenti delle prenotazioni (M11), con chiamate HTTP vere, PostGIS e Redis in
// Testcontainers e un provider di pagamento finto: mai chiamate a Stripe.
package it.unical.geosentinel.payment;

import it.unical.geosentinel.identity.domain.Role;
import it.unical.geosentinel.identity.domain.User;
import it.unical.geosentinel.payment.application.PaymentReconciliationJob;
import it.unical.geosentinel.payment.application.port.PaymentProvider;
import it.unical.geosentinel.payment.application.port.PaymentProvider.CheckoutSession;
import it.unical.geosentinel.payment.application.port.PaymentProvider.ProviderStatus;
import it.unical.geosentinel.shared.domain.exception.PaymentUnavailableException;
import it.unical.geosentinel.support.AbstractIntegrationTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.JsonNode;

import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Verifica prenotazione con pagamento, conferma, scadenza, rimborso e concorrenza.
 */
@TestPropertySource(properties = {"geosentinel.payments.enabled=true", "geosentinel.payments.stripe-secret-key=sk_test_x"})
class BookingPaymentIT extends AbstractIntegrationTest {
    private static final PaymentUnavailableException DOWN = new PaymentUnavailableException("down", null);

    @MockitoBean
    private PaymentProvider provider;
    @Autowired
    private PaymentReconciliationJob job;

    private final LocalDate checkIn = LocalDate.now(ZoneOffset.UTC).plusDays(10);
    private UUID refugeId;
    private User hiker;
    private String token;

    /** Rifugio da 10 posti a 35 € e un provider che crea una sessione per ogni pagamento. */
    @BeforeEach
    void setUp() {
        refugeId = insertRefuge(10, createUser(Role.PARK_MANAGER).getId());
        setPrice(3500);
        hiker = createUser(Role.HIKER);
        token = tokenFor(hiker);
        when(provider.createCheckout(any(), anyInt(), anyString(), any())).thenAnswer(call -> {
            String ref = "cs_" + call.getArgument(0);
            return new CheckoutSession(ref, "https://checkout.stripe.com/c/pay/" + ref);
        });
        when(provider.fetchStatus(anyString())).thenReturn(ProviderStatus.OPEN);
        when(provider.expire(anyString())).thenReturn(ProviderStatus.EXPIRED);
    }

    /** Con un prezzo la prenotazione nasce in attesa con l'URL; il sync dopo il pagamento la conferma. */
    @Test
    void paidBookingIsConfirmedBySync() {
        assertThat(json(call(HttpMethod.GET, "/api/v1/refuges/" + refugeId, token, null).body()).get("onlinePayment").asBoolean()).isTrue();
        JsonNode booking = json(book(token, UUID.randomUUID()).body());
        assertThat(booking.get("status").asString()).isEqualTo("PENDING_PAYMENT");
        assertThat(booking.get("checkoutUrl").asString()).startsWith("https://checkout.stripe.com/");
        assertThat(booking.get("paymentExpiresAt").isNull()).isFalse();
        assertThat(booking.get("paidOnline").asBoolean()).isFalse();
        verify(provider).createCheckout(any(), eq(7000), eq("Prenotazione Rifugio Test"), any());

        // Non ancora pagata: il sync non conferma.
        assertThat(json(sync(id(booking)).body()).get("status").asString()).isEqualTo("PENDING_PAYMENT");
        when(provider.fetchStatus(anyString())).thenReturn(ProviderStatus.PAID);
        JsonNode paid = json(sync(id(booking)).body());
        assertThat(paid.get("status").asString()).isEqualTo("CONFIRMED");
        assertThat(paid.get("paidOnline").asBoolean()).isTrue();
        assertThat(paid.get("checkoutUrl").isNull()).isTrue();
        assertThat(json(call(HttpMethod.GET, "/api/v1/bookings/my", token, null).body())
                .at("/content/0/paidOnline").asBoolean()).isTrue();
    }

    /** Senza prezzo, gratis o sotto il minimo di Stripe si prenota come prima, senza chiamare il provider. */
    @Test
    void unpricedFreeAndTinyTotalsAreConfirmedAtOnce() {
        for (Integer price : new Integer[]{null, 0, 24}) {
            setPrice(price);
            HttpResult booking = book(token, UUID.randomUUID());
            assertThat(booking.status()).isEqualTo(201);
            assertThat(json(booking.body()).get("status").asString()).isEqualTo("CONFIRMED");
            assertThat(json(booking.body()).get("paidOnline").asBoolean()).isFalse();
        }
        verify(provider, never()).createCheckout(any(), anyInt(), anyString(), any());
    }

    /** Stripe giù → 503 con Retry-After; il ritentativo con la stessa chiave dà l'URL, il successivo lo stesso URL. */
    @Test
    void retryAfterAnOutageReusesTheSameBookingAndUrl() {
        UUID key = UUID.randomUUID();
        doThrow(DOWN).when(provider).createCheckout(any(), anyInt(), anyString(), any());
        HttpResult failed = book(token, key);
        assertThat(failed.status()).isEqualTo(503);
        assertThat(json(failed.body()).get("type").asString()).endsWith("/payment-unavailable");
        assertThat(failed.headers().getFirst("Retry-After")).isEqualTo("5");

        doAnswer(call -> new CheckoutSession("cs_retry", "https://checkout.stripe.com/retry"))
                .when(provider).createCheckout(any(), anyInt(), anyString(), any());
        HttpResult retry = book(token, key);
        assertThat(retry.status()).isEqualTo(200);
        assertThat(json(retry.body()).get("checkoutUrl").asString()).isEqualTo("https://checkout.stripe.com/retry");
        clearInvocations(provider);
        assertThat(json(book(token, key).body()).get("checkoutUrl").asString()).isEqualTo("https://checkout.stripe.com/retry");
        verify(provider, never()).createCheckout(any(), anyInt(), anyString(), any());
        assertThat(count("payments")).isEqualTo(1);
    }

    /** Anche il sync crea la pagina mancante, così "Paga ora" funziona dopo un errore alla prenotazione. */
    @Test
    void syncCreatesAMissingCheckout() {
        doThrow(DOWN).when(provider).createCheckout(any(), anyInt(), anyString(), any());
        book(token, UUID.randomUUID());
        doAnswer(call -> new CheckoutSession("cs_sync", "https://checkout.stripe.com/sync"))
                .when(provider).createCheckout(any(), anyInt(), anyString(), any());
        assertThat(json(sync(onlyBooking()).body()).get("checkoutUrl").asString()).isEqualTo("https://checkout.stripe.com/sync");
    }

    /** Passati i 5 minuti per creare la pagina: 409 payment-expired, prenotazione annullata e posti liberi. */
    @Test
    void tooLateToCreateTheCheckout() {
        UUID key = UUID.randomUUID();
        doThrow(DOWN).when(provider).createCheckout(any(), anyInt(), anyString(), any());
        book(token, key);
        jdbcTemplate.update("UPDATE payments SET expires_at = now() + interval '29 minutes'");
        HttpResult late = book(token, key);
        assertThat(late.status()).isEqualTo(409);
        assertThat(json(late.body()).get("type").asString()).endsWith("/payment-expired");
        assertThat(bookingStatus(onlyBooking())).isEqualTo("CANCELLED");
        assertThat(json(book(token, key).body()).get("status").asString()).isEqualTo("CANCELLED");
    }

    /** Mentre Stripe è lento su una prenotazione, un'altra dello stesso rifugio non aspetta il lock. */
    @Test
    void slowProviderDoesNotBlockTheRefuge() throws Exception {
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicBoolean insideTransaction = new AtomicBoolean(true);
        doAnswer(call -> {
            insideTransaction.set(TransactionSynchronizationManager.isActualTransactionActive());
            entered.countDown();
            release.await(20, TimeUnit.SECONDS);
            return new CheckoutSession("cs_slow", "https://checkout.stripe.com/slow");
        }).when(provider).createCheckout(any(), anyInt(), anyString(), any());

        CompletableFuture<HttpResult> slow = CompletableFuture.supplyAsync(() -> book(token, UUID.randomUUID()));
        try {
            assertThat(entered.await(10, TimeUnit.SECONDS)).isTrue();
            assertThat(insideTransaction).isFalse();
            // Il prezzo si cambia prendendo lo stesso lock: se fosse occupato darebbe 409 dopo 3 secondi.
            assertThat(call(HttpMethod.PATCH, "/api/v1/refuges/" + refugeId + "/price", obtainToken(Role.ADMIN),
                    "{\"pricePerNightCents\":null}").status()).isEqualTo(200);
            assertThat(book(obtainToken(Role.HIKER), UUID.randomUUID()).status()).isEqualTo(201);
        } finally {
            release.countDown();
        }
        assertThat(slow.get(20, TimeUnit.SECONDS).status()).isEqualTo(201);
    }

    /** I posti in attesa contano: 20 prenotazioni da un posto su 10 letti danno 10 × 201 e 10 × 409. */
    @RepeatedTest(5)
    void pendingBookingsCountTowardsCapacity() throws Exception {
        List<String> tokens = IntStream.range(0, 20).mapToObj(i -> obtainToken(Role.HIKER)).toList();
        List<Integer> statuses = runConcurrently(20, i -> book(tokens.get(i), UUID.randomUUID(), 1).status());
        assertThat(statuses).filteredOn(s -> s == 201).hasSize(10);
        assertThat(statuses).filteredOn(s -> s == 409).hasSize(10);

        // Contano anche per la disponibilità e per la riduzione dei posti.
        assertThat(json(call(HttpMethod.GET, "/api/v1/refuges/%s/availability?from=%s&to=%s".formatted(refugeId, checkIn,
                checkIn.plusDays(1)), token, null).body()).at("/availableBedsPerNight/" + checkIn).asInt()).isZero();
        assertThat(call(HttpMethod.PATCH, "/api/v1/refuges/" + refugeId + "/capacity", obtainToken(Role.ADMIN),
                "{\"capacity\":9}").status()).isEqualTo(409);
    }

    /** Anche le prenotazioni in attesa contano nel limite di 5 per utente. */
    @Test
    void pendingBookingsCountTowardsTheUserLimit() {
        for (int i = 0; i < 5; i++) {
            assertThat(book(token, UUID.randomUUID(), 1).status()).isEqualTo(201);
        }
        assertThat(book(token, UUID.randomUUID(), 1).status()).isEqualTo(422);
    }

    /** Dieci ritentativi simultanei con la stessa chiave: una prenotazione, un pagamento, un solo URL. */
    @RepeatedTest(20)
    void concurrentRetriesShareOneCheckout() throws Exception {
        UUID key = UUID.randomUUID();
        List<HttpResult> results = runConcurrently(10, i -> book(token, key));
        assertThat(results).allMatch(r -> r.status() == 200 || r.status() == 201);
        assertThat(results.stream().map(r -> json(r.body()).get("checkoutUrl").asString()).distinct()).hasSize(1);
        assertThat(count("bookings")).isEqualTo(1);
        assertThat(count("payments")).isEqualTo(1);
        // Nessun ritentativo deve chiudere la sessione degli altri.
        verify(provider, never()).expire(anyString());
    }

    /** Il job fa scadere un pagamento vecchio e libera i posti. */
    @Test
    void jobExpiresUnpaidBookings() {
        String booking = id(json(book(token, UUID.randomUUID()).body()));
        job.reconcileOpenPayments();
        assertThat(bookingStatus(booking)).isEqualTo("PENDING_PAYMENT");
        jdbcTemplate.update("UPDATE payments SET expires_at = now() - interval '1 minute'");
        job.reconcileOpenPayments();
        assertThat(bookingStatus(booking)).isEqualTo("CANCELLED");
        assertThat(paymentStatus()).isEqualTo("EXPIRED");
    }

    /** Gara all'ultimo secondo: scaduta, ma Stripe dice che è stata pagata → confermata. */
    @Test
    void expiredButPaidIsConfirmed() {
        String booking = id(json(book(token, UUID.randomUUID()).body()));
        jdbcTemplate.update("UPDATE payments SET expires_at = now() - interval '1 minute'");
        when(provider.expire(anyString())).thenReturn(ProviderStatus.PAID);
        job.reconcileOpenPayments();
        assertThat(bookingStatus(booking)).isEqualTo("CONFIRMED");
        assertThat(paymentStatus()).isEqualTo("PAID");
    }

    /** Il job conferma anche un pagamento di cui l'app non ha mai chiesto l'esito. */
    @Test
    void jobConfirmsPaidBookings() {
        String booking = id(json(book(token, UUID.randomUUID()).body()));
        when(provider.fetchStatus(anyString())).thenReturn(ProviderStatus.PAID);
        job.reconcileOpenPayments();
        assertThat(bookingStatus(booking)).isEqualTo("CONFIRMED");
    }

    /** Annullare una prenotazione pagata la rimborsa una volta sola, anche con un secondo annullamento. */
    @Test
    void cancellingAPaidBookingRefundsOnce() {
        String booking = paidBooking();
        assertThat(cancel(booking).status()).isEqualTo(204);
        assertThat(bookingStatus(booking)).isEqualTo("CANCELLED");
        assertThat(paymentStatus()).isEqualTo("REFUNDED");
        assertThat(cancel(booking).status()).isEqualTo(204);
        verify(provider, times(1)).refund(anyString(), any());
        assertThat(json(call(HttpMethod.GET, "/api/v1/bookings/" + booking, token, null).body())
                .get("paidOnline").asBoolean()).isTrue();
    }

    /** Stripe giù durante il rimborso → 503 e prenotazione ancora valida; il job poi completa. */
    @Test
    void refundOutageKeepsTheBookingUntilTheJobCompletes() {
        String booking = paidBooking();
        doThrow(DOWN).when(provider).refund(anyString(), any());
        assertThat(cancel(booking).status()).isEqualTo(503);
        assertThat(bookingStatus(booking)).isEqualTo("CONFIRMED");
        assertThat(paymentStatus()).isEqualTo("CLOSING");

        doAnswer(call -> null).when(provider).refund(anyString(), any());
        job.reconcileOpenPayments();
        assertThat(bookingStatus(booking)).isEqualTo("CANCELLED");
        assertThat(paymentStatus()).isEqualTo("REFUNDED");
    }

    /** Dieci annullamenti simultanei: nessun errore e stato finale coerente. */
    @RepeatedTest(5)
    void concurrentCancellationsEndRefunded() throws Exception {
        String booking = paidBooking();
        List<Integer> statuses = runConcurrently(10, i -> cancel(booking).status());
        assertThat(statuses).allMatch(s -> s == 204);
        assertThat(bookingStatus(booking)).isEqualTo("CANCELLED");
        assertThat(paymentStatus()).isEqualTo("REFUNDED");
    }

    /** Annullamento e sync simultanei su una prenotazione appena pagata: mai annullata senza rimborso. */
    @RepeatedTest(5)
    void cancelRacingWithSyncNeverLosesTheMoney() throws Exception {
        String booking = id(json(book(token, UUID.randomUUID()).body()));
        when(provider.fetchStatus(anyString())).thenReturn(ProviderStatus.PAID);
        when(provider.expire(anyString())).thenReturn(ProviderStatus.PAID);
        runConcurrently(2, i -> i == 0 ? cancel(booking).status() : sync(booking).status());
        assertThat(bookingStatus(booking)).isEqualTo("CANCELLED");
        assertThat(paymentStatus()).isEqualTo("REFUNDED");
    }

    /** Annullare una prenotazione in attesa chiude la sessione; se risulta pagata, la rimborsa. */
    @Test
    void cancellingAPendingBookingClosesOrRefunds() {
        String unpaid = id(json(book(token, UUID.randomUUID()).body()));
        assertThat(cancel(unpaid).status()).isEqualTo(204);
        assertThat(bookingStatus(unpaid)).isEqualTo("CANCELLED");
        verify(provider, never()).refund(anyString(), any());

        String paidMeanwhile = id(json(book(token, UUID.randomUUID()).body()));
        when(provider.expire(anyString())).thenReturn(ProviderStatus.PAID);
        assertThat(cancel(paidMeanwhile).status()).isEqualTo(204);
        assertThat(bookingStatus(paidMeanwhile)).isEqualTo("CANCELLED");
        verify(provider, times(1)).refund(anyString(), any());
    }

    /** Dopo il giorno di arrivo una prenotazione pagata non si annulla e non si rimborsa. */
    @Test
    void noRefundAfterCheckIn() {
        String booking = paidBooking();
        jdbcTemplate.update("UPDATE bookings SET check_in = current_date - 2, check_out = current_date + 1");
        assertThat(cancel(booking).status()).isEqualTo(422);
        assertThat(paymentStatus()).isEqualTo("PAID");
        verify(provider, never()).refund(anyString(), any());
    }

    /** Prenotazioni altrui: 404 su sync e annullamento, senza toccare il pagamento; senza token 401. */
    @Test
    void otherUsersGet404() {
        String booking = paidBooking();
        String other = obtainToken(Role.HIKER);
        clearInvocations(provider);
        assertThat(call(HttpMethod.POST, "/api/v1/bookings/" + booking + "/payment/sync", other, null).status()).isEqualTo(404);
        assertThat(call(HttpMethod.DELETE, "/api/v1/bookings/" + booking, other, null).status()).isEqualTo(404);
        assertThat(call(HttpMethod.POST, "/api/v1/bookings/" + booking + "/payment/sync", null, null).status()).isEqualTo(401);
        assertThat(paymentStatus()).isEqualTo("PAID");
        verify(provider, never()).expire(anyString());
    }

    /** Cancellazione dell'account: funziona anche con Stripe giù; il job rimborsa e user_id resta NULL. */
    @Test
    void accountDeletionRefundsAndDetachesPayments() {
        paidBooking();
        book(token, UUID.randomUUID());
        doThrow(DOWN).when(provider).expire(anyString());
        assertThat(call(HttpMethod.DELETE, "/api/v1/users/me", token, null).status()).isEqualTo(204);
        assertThat(jdbcTemplate.queryForList("SELECT DISTINCT status FROM bookings", String.class)).containsExactly("CANCELLED");
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM payments WHERE user_id IS NOT NULL", Integer.class)).isZero();
        assertThat(jdbcTemplate.queryForList("SELECT DISTINCT status FROM payments", String.class)).containsExactly("CLOSING");

        // Una risulta pagata e si rimborsa, l'altra si chiude.
        String paidRef = jdbcTemplate.queryForObject("SELECT provider_ref FROM payments WHERE paid_at IS NOT NULL", String.class);
        doAnswer(call -> call.getArgument(0).equals(paidRef) ? ProviderStatus.PAID : ProviderStatus.EXPIRED)
                .when(provider).expire(anyString());
        job.reconcileOpenPayments();
        verify(provider, times(1)).refund(eq(paidRef), any());
        assertThat(jdbcTemplate.queryForList("SELECT status FROM payments ORDER BY status", String.class))
                .containsExactly("EXPIRED", "REFUNDED");
    }

    private String paidBooking() {
        String booking = id(json(book(token, UUID.randomUUID()).body()));
        when(provider.fetchStatus(anyString())).thenReturn(ProviderStatus.PAID);
        assertThat(json(sync(booking).body()).get("status").asString()).isEqualTo("CONFIRMED");
        // Da qui chiudere la sessione risponde che è pagata, come Stripe.
        when(provider.expire(anyString())).thenReturn(ProviderStatus.PAID);
        return booking;
    }

    private void setPrice(Integer cents) {
        jdbcTemplate.update("UPDATE refuges SET price_per_night_cents = ?", cents);
    }

    private HttpResult book(String bearer, UUID key) {
        return book(bearer, key, 2);
    }

    private HttpResult book(String bearer, UUID key, int guests) {
        return call(HttpMethod.POST, "/api/v1/bookings", bearer, """
                {"refugeId":"%s","checkIn":"%s","checkOut":"%s","guests":%d}
                """.formatted(refugeId, checkIn, checkIn.plusDays(1), guests), Map.of("Idempotency-Key", key.toString()));
    }

    private HttpResult sync(String bookingId) {
        return call(HttpMethod.POST, "/api/v1/bookings/" + bookingId + "/payment/sync", token, null);
    }

    private HttpResult cancel(String bookingId) {
        return call(HttpMethod.DELETE, "/api/v1/bookings/" + bookingId, token, null);
    }

    private static String id(JsonNode booking) {
        return booking.get("id").asString();
    }

    private String onlyBooking() {
        return jdbcTemplate.queryForObject("SELECT id::text FROM bookings", String.class);
    }

    private String bookingStatus(String id) {
        return jdbcTemplate.queryForObject("SELECT status FROM bookings WHERE id = ?::uuid", String.class, id);
    }

    private String paymentStatus() {
        return jdbcTemplate.queryForObject("SELECT status FROM payments", String.class);
    }

    private int count(String table) {
        return jdbcTemplate.queryForObject("SELECT count(*) FROM " + table, Integer.class);
    }
}
