// Test di integrazione dei pagamenti delle prenotazioni (M11), con chiamate HTTP vere, PostGIS e Redis in
// Testcontainers e un provider di pagamento finto: mai chiamate a Stripe.
package it.unical.geosentinel.payment;

import it.unical.geosentinel.identity.domain.Role;
import it.unical.geosentinel.identity.domain.User;
import it.unical.geosentinel.payment.application.PaymentReconciliationJob;
import it.unical.geosentinel.payment.application.port.PaymentProvider;
import it.unical.geosentinel.payment.application.port.PaymentProvider.CheckoutSession;
import it.unical.geosentinel.payment.application.port.PaymentProvider.ProviderStatus;
import it.unical.geosentinel.payment.domain.PaymentMethod;
import it.unical.geosentinel.shared.domain.exception.PaymentUnavailableException;
import it.unical.geosentinel.support.AbstractIntegrationTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.mockito.invocation.InvocationOnMock;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.JsonNode;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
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
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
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
    /** Sessioni presso il provider finto, per id: lo stato cambia come su Stripe. */
    private final Map<String, ProviderStatus> sessions = new ConcurrentHashMap<>();
    /** Metodo con cui è stata creata ogni sessione. */
    private final Map<String, PaymentMethod> methods = new ConcurrentHashMap<>();
    /** Sessioni rimborsate. */
    private final Map<String, Boolean> refunded = new ConcurrentHashMap<>();

    /** Rifugio da 10 posti a 35 € e un provider che crea una sessione per ogni pagamento. */
    @BeforeEach
    void setUp() {
        refugeId = insertRefuge(10, createUser(Role.PARK_MANAGER).getId());
        setPrice(3500);
        hiker = createUser(Role.HIKER);
        token = tokenFor(hiker);
        sessions.clear();
        methods.clear();
        refunded.clear();
        providerUp();
        when(provider.fetchStatus(anyString())).thenAnswer(call -> sessions.get(call.<String>getArgument(0)));
        stubExpire();
        doAnswer(call -> refunded.put(call.getArgument(0), true)).when(provider).refund(anyString(), any());
    }

    /** Con un prezzo la prenotazione nasce in attesa; si sceglie il metodo e il sync dopo il pagamento la conferma. */
    @Test
    void paidBookingIsConfirmedBySync() {
        assertThat(json(call(HttpMethod.GET, "/api/v1/refuges/" + refugeId, token, null).body()).get("onlinePayment").asBoolean()).isTrue();
        JsonNode booking = json(book(token, UUID.randomUUID()).body());
        assertThat(booking.get("status").asString()).isEqualTo("PENDING_PAYMENT");
        assertThat(booking.get("checkoutUrl").isNull()).isTrue();
        assertThat(booking.get("paymentMethod").isNull()).isTrue();
        assertThat(booking.get("paymentExpiresAt").isNull()).isFalse();
        assertThat(booking.get("paidOnline").asBoolean()).isFalse();
        assertThat(sessions).isEmpty();

        JsonNode started = json(checkout(id(booking), "PAYPAL").body());
        assertThat(started.get("status").asString()).isEqualTo("PENDING_PAYMENT");
        assertThat(started.get("paymentMethod").asString()).isEqualTo("PAYPAL");
        assertThat(started.get("checkoutUrl").asString()).startsWith("https://checkout.stripe.com/");
        // La sessione dura 31 minuti più del pagamento: si può scegliere fino all'ultimo.
        verify(provider).createCheckout(any(), eq(1), eq(PaymentMethod.PAYPAL), eq(7000), eq("Prenotazione Rifugio Test"),
                eq(Instant.parse(booking.get("paymentExpiresAt").asString()).plus(Duration.ofMinutes(31))));

        // Non ancora pagata: il sync non conferma.
        assertThat(json(sync(id(booking)).body()).get("status").asString()).isEqualTo("PENDING_PAYMENT");
        pay();
        JsonNode paid = json(sync(id(booking)).body());
        assertThat(paid.get("status").asString()).isEqualTo("CONFIRMED");
        assertThat(paid.get("paidOnline").asBoolean()).isTrue();
        assertThat(paid.get("paymentMethod").asString()).isEqualTo("PAYPAL");
        assertThat(paid.get("checkoutUrl").isNull()).isTrue();
        assertThat(json(call(HttpMethod.GET, "/api/v1/bookings/my", token, null).body())
                .at("/content/0/paidOnline").asBoolean()).isTrue();

        // Non è più in attesa: 200 con lo stato attuale, senza chiamare il provider.
        clearInvocations(provider);
        HttpResult again = checkout(id(booking), "CARD");
        assertThat(again.status()).isEqualTo(200);
        assertThat(json(again.body()).get("status").asString()).isEqualTo("CONFIRMED");
        verifyNoInteractions(provider);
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
        verify(provider, never()).createCheckout(any(), anyInt(), any(), anyInt(), anyString(), any());
    }

    /** La prenotazione non chiama Stripe; con Stripe giù la scelta dà 503 con Retry-After e poi si riprova. */
    @Test
    void checkoutOutageCanBeRetried() {
        UUID key = UUID.randomUUID();
        doThrow(DOWN).when(provider).createCheckout(any(), anyInt(), any(), anyInt(), anyString(), any());
        assertThat(book(token, key).status()).isEqualTo(201);
        String booking = onlyBooking();
        HttpResult failed = checkout(booking, "CARD");
        assertThat(failed.status()).isEqualTo(503);
        assertThat(json(failed.body()).get("type").asString()).endsWith("/payment-unavailable");
        assertThat(failed.headers().getFirst("Retry-After")).isEqualTo("5");
        assertThat(bookingStatus(booking)).isEqualTo("PENDING_PAYMENT");

        providerUp();
        HttpResult retry = checkout(booking, "CARD");
        assertThat(retry.status()).isEqualTo(200);
        // Stesso tentativo, quindi stessa chiave verso Stripe: se la prima richiesta era arrivata, è la stessa sessione.
        verify(provider, times(2)).createCheckout(any(), eq(1), eq(PaymentMethod.CARD), anyInt(), anyString(), any());
        // Il retry della prenotazione restituisce la stessa pagina.
        assertThat(json(book(token, key).body()).get("checkoutUrl")).isEqualTo(json(retry.body()).get("checkoutUrl"));
        assertThat(count("payments")).isEqualTo(1);
    }

    /** Dopo un errore si può cambiare metodo: il tentativo cambia, mai la stessa chiave con un altro metodo. */
    @Test
    void methodCanChangeAfterAnOutage() {
        String booking = id(json(book(token, UUID.randomUUID()).body()));
        doThrow(DOWN).when(provider).createCheckout(any(), anyInt(), any(), anyInt(), anyString(), any());
        assertThat(checkout(booking, "CARD").status()).isEqualTo(503);
        providerUp();
        assertThat(checkout(booking, "PAYPAL").status()).isEqualTo(200);
        verify(provider).createCheckout(any(), eq(2), eq(PaymentMethod.PAYPAL), anyInt(), anyString(), any());
    }

    /** Doppio tocco sullo stesso metodo: un solo URL e una sola sessione. */
    @Test
    void sameMethodReturnsTheSamePage() {
        String booking = id(json(book(token, UUID.randomUUID()).body()));
        String first = url(checkout(booking, "CARD"));
        assertThat(url(checkout(booking, "CARD"))).isEqualTo(first);
        assertThat(sessions).hasSize(1);
    }

    /** Carta → PayPal → carta: tre sessioni, le prime due chiuse. */
    @Test
    void changingMethodClosesThePreviousSession() {
        String booking = id(json(book(token, UUID.randomUUID()).body()));
        String card = url(checkout(booking, "CARD"));
        String paypal = url(checkout(booking, "PAYPAL"));
        String cardAgain = url(checkout(booking, "CARD"));
        assertThat(List.of(card, paypal, cardAgain)).doesNotHaveDuplicates();
        assertThat(sessions).hasSize(3);
        assertOnlySavedSessionIsOpen();
        // Le sessioni chiuse per cambiare metodo non annullano niente.
        job.reconcileOpenPayments();
        assertThat(bookingStatus(booking)).isEqualTo("PENDING_PAYMENT");
    }

    /** Cambio con la prima sessione già pagata: confermata, e nessuna nuova sessione. */
    @Test
    void changingMethodAfterPayingConfirms() {
        String booking = id(json(book(token, UUID.randomUUID()).body()));
        checkout(booking, "CARD");
        pay();
        JsonNode result = json(checkout(booking, "PAYPAL").body());
        assertThat(result.get("status").asString()).isEqualTo("CONFIRMED");
        assertThat(result.get("paymentMethod").asString()).isEqualTo("CARD");
        assertThat(result.get("checkoutUrl").isNull()).isTrue();
        assertThat(sessions).hasSize(1);
    }

    /** Anche lo stesso metodo, se la sessione è già pagata, conferma senza riaprire la pagina. */
    @Test
    void sameMethodAfterPayingConfirms() {
        String booking = id(json(book(token, UUID.randomUUID()).body()));
        checkout(booking, "CARD");
        pay();
        assertThat(json(checkout(booking, "CARD").body()).get("status").asString()).isEqualTo("CONFIRMED");
        assertThat(sessions).hasSize(1);
    }

    /** Sessione completata ma non ancora incassata: non se ne apre un'altra. */
    @Test
    void methodCannotChangeWhileThePreviousPaymentIsProcessing() {
        String booking = id(json(book(token, UUID.randomUUID()).body()));
        checkout(booking, "PAYPAL");
        doReturn(ProviderStatus.OPEN).when(provider).expire(anyString());
        assertThat(checkout(booking, "CARD").status()).isEqualTo(503);
        assertThat(sessions).hasSize(1);
        expireNow();
        assertThat(checkout(booking, "CARD").status()).isEqualTo(503);
        assertThat(bookingStatus(booking)).isEqualTo("PENDING_PAYMENT");
    }

    /** Sessione nuova non creata dopo aver chiuso la vecchia: la scelta successiva non riceve l'URL morto. */
    @Test
    void failedChangeNeverHandsOutAClosedPage() {
        String booking = id(json(book(token, UUID.randomUUID()).body()));
        String dead = url(checkout(booking, "CARD"));
        doThrow(DOWN).when(provider).createCheckout(any(), anyInt(), any(), anyInt(), anyString(), any());
        assertThat(checkout(booking, "PAYPAL").status()).isEqualTo(503);
        assertThat(json(sync(booking).body()).get("checkoutUrl").isNull()).isTrue();
        providerUp();
        assertThat(url(checkout(booking, "CARD"))).isNotEqualTo(dead);
        assertOnlySavedSessionIsOpen();
    }

    /** Sessione chiusa ma non ancora sostituita: sync e job non annullano, e il metodo torna da scegliere. */
    @Test
    void sessionClosedBeforeOurExpiryDoesNotCancel() {
        String booking = id(json(book(token, UUID.randomUUID()).body()));
        String dead = url(checkout(booking, "CARD"));
        sessions.replaceAll((ref, status) -> ProviderStatus.EXPIRED);
        JsonNode synced = json(sync(booking).body());
        assertThat(synced.get("status").asString()).isEqualTo("PENDING_PAYMENT");
        assertThat(synced.get("checkoutUrl").isNull()).isTrue();
        assertThat(synced.get("paymentMethod").isNull()).isTrue();
        assertThat(url(checkout(booking, "CARD"))).isNotEqualTo(dead);

        sessions.replaceAll((ref, status) -> ProviderStatus.EXPIRED);
        job.reconcileOpenPayments();
        assertThat(bookingStatus(booking)).isEqualTo("PENDING_PAYMENT");

        // Anche scegliendo lo stesso metodo prima di ogni sync.
        String again = url(checkout(booking, "PAYPAL"));
        sessions.replaceAll((ref, status) -> ProviderStatus.EXPIRED);
        assertThat(url(checkout(booking, "PAYPAL"))).isNotEqualTo(again);
        assertOnlySavedSessionIsOpen();
    }

    /** Scelta dopo la scadenza: 409 payment-expired e posti liberi; pagata in tempo, invece, confermata. */
    @Test
    void choosingAfterTheExpiry() {
        String never = id(json(book(token, UUID.randomUUID()).body()));
        expireNow();
        HttpResult late = checkout(never, "CARD");
        assertThat(late.status()).isEqualTo(409);
        assertThat(json(late.body()).get("type").asString()).endsWith("/payment-expired");
        assertThat(bookingStatus(never)).isEqualTo("CANCELLED");
        assertThat(checkout(never, "CARD").status()).isEqualTo(200);
        assertThat(sessions).isEmpty();

        String opened = id(json(book(token, UUID.randomUUID()).body()));
        checkout(opened, "CARD");
        expireNow();
        assertThat(checkout(opened, "PAYPAL").status()).isEqualTo(409);
        assertThat(sessions.values()).containsExactly(ProviderStatus.EXPIRED);

        String paid = id(json(book(token, UUID.randomUUID()).body()));
        checkout(paid, "CARD");
        pay();
        expireNow();
        assertThat(json(checkout(paid, "PAYPAL").body()).get("status").asString()).isEqualTo("CONFIRMED");
    }

    /** Corpo senza metodo, o con un metodo sconosciuto: 400. */
    @Test
    void invalidMethodIsRejected() {
        String booking = id(json(book(token, UUID.randomUUID()).body()));
        for (String body : new String[]{"{}", "{\"method\":null}", "{\"method\":\"BITCOIN\"}"}) {
            assertThat(call(HttpMethod.POST, "/api/v1/bookings/" + booking + "/payment/checkout", token, body).status())
                    .as(body).isEqualTo(400);
        }
        assertThat(sessions).isEmpty();
    }

    /** Mentre Stripe è lento su una prenotazione, un'altra dello stesso rifugio non aspetta. */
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
        }).when(provider).createCheckout(any(), anyInt(), any(), anyInt(), anyString(), any());

        String booking = id(json(book(token, UUID.randomUUID()).body()));
        CompletableFuture<HttpResult> slow = CompletableFuture.supplyAsync(() -> checkout(booking, "CARD"));
        try {
            assertThat(entered.await(10, TimeUnit.SECONDS)).isTrue();
            assertThat(insideTransaction).isFalse();
            // Il prezzo si cambia prendendo il lock del rifugio: se fosse occupato darebbe 409 dopo 3 secondi.
            assertThat(call(HttpMethod.PATCH, "/api/v1/refuges/" + refugeId + "/price", obtainToken(Role.ADMIN),
                    "{\"pricePerNightCents\":null}").status()).isEqualTo(200);
            assertThat(book(obtainToken(Role.HIKER), UUID.randomUUID()).status()).isEqualTo(201);
        } finally {
            release.countDown();
        }
        assertThat(slow.get(20, TimeUnit.SECONDS).status()).isEqualTo(200);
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

    /** Dieci ritentativi simultanei con la stessa chiave: una prenotazione e un pagamento. */
    @RepeatedTest(5)
    void concurrentRetriesShareOneBooking() throws Exception {
        UUID key = UUID.randomUUID();
        List<HttpResult> results = runConcurrently(10, i -> book(token, key));
        assertThat(results).allMatch(r -> r.status() == 200 || r.status() == 201);
        assertThat(count("bookings")).isEqualTo(1);
        assertThat(count("payments")).isEqualTo(1);
    }

    /** Dieci tocchi simultanei sullo stesso metodo: un solo URL, e nessuno chiude la sessione degli altri. */
    @RepeatedTest(20)
    void concurrentSameMethodSharesOneSession() throws Exception {
        String booking = id(json(book(token, UUID.randomUUID()).body()));
        List<HttpResult> results = runConcurrently(10, i -> checkout(booking, "CARD"));
        assertThat(results).allMatch(r -> r.status() == 200);
        assertThat(results.stream().map(this::url).distinct()).hasSize(1);
        assertThat(sessions).hasSize(1);
        assertOnlySavedSessionIsOpen();
    }

    /** Metodi diversi in parallelo: resta aperta solo la sessione salvata. */
    @RepeatedTest(20)
    void concurrentDifferentMethodsLeaveOneSessionOpen() throws Exception {
        String booking = id(json(book(token, UUID.randomUUID()).body()));
        List<Integer> statuses = runConcurrently(6, i -> checkout(booking, i % 2 == 0 ? "CARD" : "PAYPAL").status());
        assertThat(statuses).allMatch(s -> s == 200 || s == 503).contains(200);
        assertOnlySavedSessionIsOpen();
        assertThat(bookingStatus(booking)).isEqualTo("PENDING_PAYMENT");
        url(checkout(booking, "CARD"));
        assertOnlySavedSessionIsOpen();
    }

    /** Mentre Stripe crea la pagina della carta un'altra richiesta sceglie PayPal: quella della carta non si salva come PayPal. */
    @Test
    void overtakenSessionIsClosedAndNeverSaved() {
        String booking = id(json(book(token, UUID.randomUUID()).body()));
        duringFirstCreation(() -> checkout(booking, "PAYPAL"));
        JsonNode result = json(checkout(booking, "CARD").body());
        assertThat(result.get("paymentMethod").asString()).isEqualTo("CARD");
        assertOnlySavedSessionIsOpen();
        assertThat(methods.get(savedRef())).isEqualTo(PaymentMethod.CARD);
    }

    /** Una richiesta gemella salva la sessione, che poi viene chiusa e tolta: chi è rimasto indietro non la risalva. */
    @Test
    void lateTwinNeverSavesAClosedSession() {
        String booking = id(json(book(token, UUID.randomUUID()).body()));
        duringFirstCreation(() -> {
            checkout(booking, "CARD");
            sessions.replaceAll((ref, status) -> ProviderStatus.EXPIRED);
            sync(booking);
        });
        url(checkout(booking, "CARD"));
        assertThat(savedRef()).isNotNull();
        assertOnlySavedSessionIsOpen();
    }

    /** Cambio di metodo in gara con il sync e il job: mai annullata, e una sola sessione aperta. */
    @RepeatedTest(20)
    void changingMethodRacesWithSyncAndJob() throws Exception {
        String booking = id(json(book(token, UUID.randomUUID()).body()));
        checkout(booking, "CARD");
        runConcurrently(6, i -> switch (i % 3) {
            case 0 -> checkout(booking, i == 0 ? "PAYPAL" : "CARD").status();
            case 1 -> sync(booking).status();
            default -> {
                job.reconcileOpenPayments();
                yield 200;
            }
        });
        assertThat(bookingStatus(booking)).isEqualTo("PENDING_PAYMENT");
        assertOnlySavedSessionIsOpen();
    }

    /** Cambio di metodo in gara con un pagamento appena arrivato: confermata, pagata una volta sola. */
    @RepeatedTest(20)
    void changingMethodRacesWithAPayment() throws Exception {
        String booking = id(json(book(token, UUID.randomUUID()).body()));
        checkout(booking, "CARD");
        runConcurrently(4, i -> switch (i) {
            case 0 -> checkout(booking, "PAYPAL").status();
            case 1 -> {
                pay();
                yield 200;
            }
            case 2 -> sync(booking).status();
            default -> {
                job.reconcileOpenPayments();
                yield 200;
            }
        });
        sync(booking);
        boolean paid = sessions.containsValue(ProviderStatus.PAID);
        assertThat(bookingStatus(booking)).isEqualTo(paid ? "CONFIRMED" : "PENDING_PAYMENT");
        assertThat(sessions.values().stream().filter(st -> st == ProviderStatus.PAID).count()).isLessThanOrEqualTo(1);
        if (paid) {
            assertThat(sessions.get(savedRef())).isEqualTo(ProviderStatus.PAID);
            assertThat(sessions).doesNotContainValue(ProviderStatus.OPEN);
        }
    }

    /** Scelta in gara con annullamento, sync e un pagamento: alla fine annullata, niente di aperto, ogni incasso reso. */
    @RepeatedTest(20)
    void choosingRacesWithCancellation() throws Exception {
        String booking = id(json(book(token, UUID.randomUUID()).body()));
        checkout(booking, "CARD");
        List<Integer> statuses = runConcurrently(5, i -> switch (i) {
            case 0 -> checkout(booking, "PAYPAL").status();
            case 1 -> checkout(booking, "CARD").status();
            case 2 -> cancel(booking).status();
            case 3 -> {
                pay();
                yield 200;
            }
            default -> sync(booking).status();
        });
        assertThat(statuses).allMatch(s -> s == 200 || s == 204 || s == 503);
        assertThat(bookingStatus(booking)).isEqualTo("CANCELLED");
        assertThat(sessions).doesNotContainValue(ProviderStatus.OPEN);
        sessions.forEach((ref, status) -> assertThat(refunded.containsKey(ref)).as(ref).isEqualTo(status == ProviderStatus.PAID));
        assertThat(paymentStatus()).isIn("EXPIRED", "REFUNDED");
    }

    /** Scelta in gara con il job alla scadenza e con un pagamento dell'ultimo secondo: o confermata o annullata, mai a metà. */
    @RepeatedTest(20)
    void choosingRacesWithTheExpiry() throws Exception {
        String booking = id(json(book(token, UUID.randomUUID()).body()));
        checkout(booking, "CARD");
        runConcurrently(4, i -> switch (i) {
            case 0 -> checkout(booking, "PAYPAL").status();
            case 1 -> {
                pay();
                yield 200;
            }
            default -> {
                expireNow();
                job.reconcileOpenPayments();
                yield 200;
            }
        });
        job.reconcileOpenPayments();
        boolean paid = sessions.containsValue(ProviderStatus.PAID);
        assertThat(bookingStatus(booking)).isEqualTo(paid ? "CONFIRMED" : "CANCELLED");
        assertThat(sessions).doesNotContainValue(ProviderStatus.OPEN);
    }

    /** Il job fa scadere un pagamento vecchio e libera i posti. */
    @Test
    void jobExpiresUnpaidBookings() {
        String booking = pendingBooking();
        job.reconcileOpenPayments();
        assertThat(bookingStatus(booking)).isEqualTo("PENDING_PAYMENT");
        expireNow();
        job.reconcileOpenPayments();
        assertThat(bookingStatus(booking)).isEqualTo("CANCELLED");
        assertThat(paymentStatus()).isEqualTo("EXPIRED");
        assertThat(sessions).doesNotContainValue(ProviderStatus.OPEN);
    }

    /** Scade anche una prenotazione di cui non si è mai scelto il metodo, senza chiamare il provider. */
    @Test
    void jobExpiresBookingsWithoutAMethod() {
        String booking = id(json(book(token, UUID.randomUUID()).body()));
        expireNow();
        job.reconcileOpenPayments();
        assertThat(bookingStatus(booking)).isEqualTo("CANCELLED");
        verifyNoInteractions(provider);
    }

    /** Gara all'ultimo secondo: scaduta, ma Stripe dice che è stata pagata → confermata. */
    @Test
    void expiredButPaidIsConfirmed() {
        String booking = pendingBooking();
        expireNow();
        pay();
        job.reconcileOpenPayments();
        assertThat(bookingStatus(booking)).isEqualTo("CONFIRMED");
        assertThat(paymentStatus()).isEqualTo("PAID");
    }

    /** Il job conferma anche un pagamento di cui l'app non ha mai chiesto l'esito. */
    @Test
    void jobConfirmsPaidBookings() {
        String booking = pendingBooking();
        pay();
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
        String booking = pendingBooking();
        pay();
        runConcurrently(2, i -> i == 0 ? cancel(booking).status() : sync(booking).status());
        assertThat(bookingStatus(booking)).isEqualTo("CANCELLED");
        assertThat(paymentStatus()).isEqualTo("REFUNDED");
    }

    /** Annullare una prenotazione in attesa chiude la sessione; se risulta pagata, la rimborsa. */
    @Test
    void cancellingAPendingBookingClosesOrRefunds() {
        String untouched = id(json(book(token, UUID.randomUUID()).body()));
        assertThat(cancel(untouched).status()).isEqualTo(204);
        assertThat(bookingStatus(untouched)).isEqualTo("CANCELLED");

        String unpaid = pendingBooking();
        assertThat(cancel(unpaid).status()).isEqualTo(204);
        assertThat(bookingStatus(unpaid)).isEqualTo("CANCELLED");
        verify(provider, never()).refund(anyString(), any());

        String paidMeanwhile = pendingBooking();
        pay();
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

    /** Prenotazioni altrui: 404 su scelta, sync e annullamento, senza toccare il pagamento; senza token 401. */
    @Test
    void otherUsersGet404() {
        String booking = paidBooking();
        String other = obtainToken(Role.HIKER);
        clearInvocations(provider);
        assertThat(call(HttpMethod.POST, "/api/v1/bookings/" + booking + "/payment/sync", other, null).status()).isEqualTo(404);
        assertThat(call(HttpMethod.POST, "/api/v1/bookings/" + booking + "/payment/checkout", other, "{\"method\":\"CARD\"}").status()).isEqualTo(404);
        assertThat(call(HttpMethod.POST, "/api/v1/bookings/" + booking + "/payment/checkout", null, "{\"method\":\"CARD\"}").status()).isEqualTo(401);
        assertThat(call(HttpMethod.DELETE, "/api/v1/bookings/" + booking, other, null).status()).isEqualTo(404);
        assertThat(call(HttpMethod.POST, "/api/v1/bookings/" + booking + "/payment/sync", null, null).status()).isEqualTo(401);
        assertThat(paymentStatus()).isEqualTo("PAID");
        verifyNoInteractions(provider);
    }

    /** Cancellazione dell'account: funziona anche con Stripe giù; il job rimborsa e user_id resta NULL. */
    @Test
    void accountDeletionRefundsAndDetachesPayments() {
        paidBooking();
        pendingBooking();
        doThrow(DOWN).when(provider).expire(anyString());
        assertThat(call(HttpMethod.DELETE, "/api/v1/users/me", token, null).status()).isEqualTo(204);
        assertThat(jdbcTemplate.queryForList("SELECT DISTINCT status FROM bookings", String.class)).containsExactly("CANCELLED");
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM payments WHERE user_id IS NOT NULL", Integer.class)).isZero();
        assertThat(jdbcTemplate.queryForList("SELECT DISTINCT status FROM payments", String.class)).containsExactly("CLOSING");

        // Una risulta pagata e si rimborsa, l'altra si chiude.
        String paidRef = jdbcTemplate.queryForObject("SELECT provider_ref FROM payments WHERE paid_at IS NOT NULL", String.class);
        stubExpire();
        job.reconcileOpenPayments();
        verify(provider, times(1)).refund(eq(paidRef), any());
        assertThat(jdbcTemplate.queryForList("SELECT status FROM payments ORDER BY status", String.class))
                .containsExactly("EXPIRED", "REFUNDED");
    }

    /** Prenotazione in attesa con la pagina della carta aperta. */
    private String pendingBooking() {
        String booking = id(json(book(token, UUID.randomUUID()).body()));
        assertThat(checkout(booking, "CARD").status()).isEqualTo(200);
        return booking;
    }

    private String paidBooking() {
        String booking = pendingBooking();
        pay();
        assertThat(json(sync(booking).body()).get("status").asString()).isEqualTo("CONFIRMED");
        return booking;
    }

    /** Il provider crea le sessioni: con lo stesso pagamento e lo stesso tentativo restituisce la stessa, come Stripe. */
    private void providerUp() {
        doAnswer(this::createSession).when(provider).createCheckout(any(), anyInt(), any(), anyInt(), anyString(), any());
    }

    private CheckoutSession createSession(InvocationOnMock call) {
        String ref = "cs_" + call.getArgument(0) + "_" + call.getArgument(1);
        // Stessa chiave con un altro metodo: Stripe risponde 400.
        assertThat(methods.computeIfAbsent(ref, r -> call.getArgument(2))).isEqualTo(call.<PaymentMethod>getArgument(2));
        sessions.putIfAbsent(ref, ProviderStatus.OPEN);
        return new CheckoutSession(ref, "https://checkout.stripe.com/c/pay/" + ref);
    }

    /** Esegue {@code other} mentre il provider sta creando la prima sessione. */
    private void duringFirstCreation(Runnable other) {
        AtomicBoolean first = new AtomicBoolean(true);
        doAnswer(call -> {
            CheckoutSession session = createSession(call);
            if (first.getAndSet(false)) {
                other.run();
            }
            return session;
        }).when(provider).createCheckout(any(), anyInt(), any(), anyInt(), anyString(), any());
    }

    /** Chiudere una sessione la fa scadere, tranne se è già pagata. */
    private void stubExpire() {
        doAnswer(call -> sessions.computeIfPresent(call.getArgument(0),
                (ref, status) -> status == ProviderStatus.OPEN ? ProviderStatus.EXPIRED : status)).when(provider).expire(anyString());
    }

    /** L'utente paga la sessione salvata, se è ancora aperta. */
    private void pay() {
        String ref = savedRef();
        if (ref != null) {
            sessions.computeIfPresent(ref, (key, status) -> status == ProviderStatus.OPEN ? ProviderStatus.PAID : status);
        }
    }

    /** Porta nel passato la scadenza dei pagamenti in attesa. */
    private void expireNow() {
        jdbcTemplate.update("UPDATE payments SET expires_at = now() - interval '1 minute' WHERE status = 'PENDING'");
    }

    private void assertOnlySavedSessionIsOpen() {
        List<String> open = sessions.entrySet().stream().filter(e -> e.getValue() == ProviderStatus.OPEN).map(Map.Entry::getKey).toList();
        String saved = savedRef();
        assertThat(open).isEqualTo(saved == null ? List.of() : List.of(saved));
        if (saved != null) {
            assertThat(jdbcTemplate.queryForObject("SELECT method FROM payments WHERE provider_ref = ?", String.class, saved))
                    .isEqualTo(methods.get(saved).name());
        }
    }

    /** Sessione salvata del pagamento più recente. */
    private String savedRef() {
        return jdbcTemplate.queryForObject("SELECT provider_ref FROM payments ORDER BY created_at DESC LIMIT 1", String.class);
    }

    private HttpResult checkout(String bookingId, String method) {
        return call(HttpMethod.POST, "/api/v1/bookings/" + bookingId + "/payment/checkout", token, "{\"method\":\"%s\"}".formatted(method));
    }

    private String url(HttpResult result) {
        assertThat(result.status()).as(result.body()).isEqualTo(200);
        String url = json(result.body()).get("checkoutUrl").asString();
        assertThat(url).startsWith("https://");
        return url;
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
