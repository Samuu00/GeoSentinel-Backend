// Test di integrazione degli skipass senza pagamento online: capienza giornaliera sotto concorrenza, giorni chiusi,
// idempotenza, limiti, visibilità e annullamento.
package it.unical.geosentinel.ski;

import it.unical.geosentinel.identity.domain.Role;
import it.unical.geosentinel.identity.domain.User;
import it.unical.geosentinel.ski.domain.SkiResort;
import it.unical.geosentinel.support.AbstractIntegrationTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import tools.jackson.databind.JsonNode;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Verifica prenotazione e annullamento degli skipass.
 */
class SkiPassIT extends AbstractIntegrationTest {
    private final LocalDate today = LocalDate.now(SkiResort.ZONE);
    private final LocalDate day = today.plusDays(10);
    private UUID resortId;
    private User hiker;
    private String token;

    /** Un impianto aperto tutto l'anno, 20 € al giorno e 10 posti. */
    @BeforeEach
    void setUp() {
        resortId = insertSkiResort(createUser(Role.PARK_MANAGER).getId(), 10, 2000);
        hiker = createUser(Role.HIKER);
        token = tokenFor(hiker);
    }

    /** Trenta richieste su dieci posti: dieci 201 e venti 409, mai un posto in più. */
    @RepeatedTest(5)
    void dailyCapacityHoldsUnderConcurrency() throws Exception {
        List<String> tokens = IntStream.range(0, 30).mapToObj(i -> obtainToken(Role.HIKER)).toList();
        List<Integer> statuses = runConcurrently(30, i -> book(tokens.get(i), UUID.randomUUID(), day, day, 1).status());
        assertThat(statuses).filteredOn(s -> s == 201).hasSize(10);
        assertThat(statuses).filteredOn(s -> s == 409).hasSize(20);
        assertThat(jdbcTemplate.queryForObject("SELECT sum(skiers) FROM ski_pass_bookings", Integer.class)).isEqualTo(10);
    }

    /** Dieci ritentativi simultanei con la stessa chiave: uno skipass solo. */
    @RepeatedTest(3)
    void concurrentRetriesCreateOnePass() throws Exception {
        UUID key = UUID.randomUUID();
        List<Integer> statuses = runConcurrently(10, i -> book(token, key, day, day, 1).status());
        assertThat(statuses).containsOnlyOnce(201).containsOnly(200, 201);
        assertThat(count()).isEqualTo(1);
    }

    /** Conta il giorno più pieno, non la somma: estremi compresi. */
    @Test
    void capacityIsCheckedDayByDay() {
        assertThat(book(obtainToken(Role.HIKER), UUID.randomUUID(), day, day.plusDays(1), 10).status()).isEqualTo(201);
        assertThat(book(token, UUID.randomUUID(), day.plusDays(1), day.plusDays(2), 1).status()).isEqualTo(409);
        assertThat(book(token, UUID.randomUUID(), day.plusDays(2), day.plusDays(3), 10).status()).isEqualTo(201);
        assertThat(book(token, UUID.randomUUID(), day.minusDays(1), day.minusDays(1), 10).status()).isEqualTo(201);
    }

    /** Un giorno chiuso su due, o uno stato sconosciuto: 422 resort-closed e nessuna riga. */
    @Test
    void closedDaysAreRejected() {
        jdbcTemplate.update("UPDATE ski_resorts SET override_status = 'CLOSED', override_until = ?", day);
        HttpResult closed = book(token, UUID.randomUUID(), day, day.plusDays(1), 1);
        assertThat(closed.status()).isEqualTo(422);
        assertThat(json(closed.body()).get("type").asString()).endsWith("/resort-closed");
        assertThat(book(token, UUID.randomUUID(), day.plusDays(1), day.plusDays(1), 1).status()).isEqualTo(201);
        jdbcTemplate.update("UPDATE ski_resorts SET override_status = NULL, override_until = NULL, season_start = NULL, season_end = NULL");
        assertThat(json(book(token, UUID.randomUUID(), day, day, 1).body()).get("type").asString()).endsWith("/resort-closed");
        assertThat(count()).isEqualTo(1);
    }

    /** Stessa chiave: 200 con lo stesso skipass anche dopo una chiusura; altro corpo → 422. */
    @Test
    void retryReturnsTheSamePass() {
        UUID key = UUID.randomUUID();
        JsonNode first = json(book(token, key, day, day, 2).body());
        assertThat(first.get("totalPriceCents").asInt()).isEqualTo(4000);
        assertThat(first.get("status").asString()).isEqualTo("CONFIRMED");
        assertThat(first.get("cancellable").asBoolean()).isTrue();
        assertThat(first.get("resortName").asString()).isEqualTo("Impianto Test");
        jdbcTemplate.update("UPDATE ski_resorts SET override_status = 'CLOSED', override_until = ?", day);
        HttpResult retry = book(token, key, day, day, 2);
        assertThat(retry.status()).isEqualTo(200);
        assertThat(json(retry.body()).get("id")).isEqualTo(first.get("id"));
        HttpResult reused = book(token, key, day, day, 3);
        assertThat(reused.status()).isEqualTo(422);
        assertThat(json(reused.body()).get("type").asString()).endsWith("/idempotency-key-reused");
        // La stessa chiave di un altro utente è un'altra prenotazione.
        assertThat(book(obtainToken(Role.HIKER), key, day.plusDays(1), day.plusDays(1), 1).status()).isEqualTo(201);
        assertThat(count()).isEqualTo(2);
    }

    /** Richieste non valide, impianto non in vendita e troppi skipass. */
    @Test
    void invalidRequests() {
        assertThat(book(token, UUID.randomUUID(), today.minusDays(1), today, 1).status()).isEqualTo(422);
        assertThat(book(token, UUID.randomUUID(), today.plusDays(366), today.plusDays(366), 1).status()).isEqualTo(422);
        assertThat(book(token, UUID.randomUUID(), day, day.plusDays(7), 1).status()).isEqualTo(422);
        assertThat(book(token, UUID.randomUUID(), day, LocalDate.of(9999, 1, 1), 1).status()).isEqualTo(422);
        assertThat(book(token, UUID.randomUUID(), day, day.minusDays(1), 1).status()).isEqualTo(422);
        assertThat(book(token, UUID.randomUUID(), day, day, 0).status()).isEqualTo(400);
        assertThat(book(token, UUID.randomUUID(), day, day, 11).status()).isEqualTo(400);
        assertThat(book(null, UUID.randomUUID(), day, day, 1).status()).isEqualTo(401);
        assertThat(call(HttpMethod.POST, "/api/v1/ski-passes", token, body(day, day, 1)).status()).isEqualTo(428);
        assertThat(call(HttpMethod.GET, "/api/v1/ski-passes/my?sort=userId", token, null).status()).isEqualTo(400);

        jdbcTemplate.update("UPDATE ski_resorts SET daily_capacity = NULL");
        assertThat(book(token, UUID.randomUUID(), day, day, 1).status()).isEqualTo(422);
        jdbcTemplate.update("UPDATE ski_resorts SET daily_capacity = 100");
        for (int i = 0; i < 5; i++) {
            assertThat(book(token, UUID.randomUUID(), day, day, 1).status()).isEqualTo(201);
        }
        assertThat(book(token, UUID.randomUUID(), day, day, 1).status()).isEqualTo(422);
    }

    /** Uno skipass altrui risulta inesistente su ogni rotta. */
    @Test
    void otherUsersPassesAreInvisible() {
        String id = json(book(token, UUID.randomUUID(), day, day, 1).body()).get("id").asString();
        String other = obtainToken(Role.ADMIN);
        String path = "/api/v1/ski-passes/" + id;
        assertThat(call(HttpMethod.GET, path, other, null).status()).isEqualTo(404);
        assertThat(call(HttpMethod.DELETE, path, other, null).status()).isEqualTo(404);
        assertThat(call(HttpMethod.POST, path + "/payment/sync", other, null).status()).isEqualTo(404);
        assertThat(call(HttpMethod.POST, path + "/payment/checkout", other, "{\"method\":\"CARD\"}").status()).isEqualTo(404);
        assertThat(json(call(HttpMethod.GET, "/api/v1/ski-passes/my", other, null).body()).at("/page/totalElements").asInt()).isZero();
        assertThat(json(call(HttpMethod.GET, "/api/v1/ski-passes/my", token, null).body()).at("/content/0/id").asString()).isEqualTo(id);
    }

    /** Annullare libera i posti ed è idempotente; dal primo giorno no, salvo chiusura. */
    @Test
    void cancellation() {
        String id = json(book(token, UUID.randomUUID(), day, day, 10).body()).get("id").asString();
        assertThat(delete(id).status()).isEqualTo(204);
        assertThat(delete(id).status()).isEqualTo(204);
        assertThat(book(token, UUID.randomUUID(), day, day, 10).status()).isEqualTo(201);

        String todayPass = json(book(token, UUID.randomUUID(), today, today, 1).body()).get("id").asString();
        assertThat(delete(todayPass).status()).isEqualTo(422);
        jdbcTemplate.update("UPDATE ski_resorts SET override_status = 'CLOSED', override_until = ?", today);
        assertThat(delete(todayPass).status()).isEqualTo(204);
    }

    /** Con l'account si annullano gli skipass futuri, non quelli già iniziati. */
    @Test
    void deletingTheAccountCancelsFuturePasses() {
        book(token, UUID.randomUUID(), day, day, 1);
        book(token, UUID.randomUUID(), today, today, 1);
        assertThat(call(HttpMethod.DELETE, "/api/v1/users/me", token, null).status()).isEqualTo(204);
        assertThat(jdbcTemplate.queryForList("SELECT status FROM ski_pass_bookings WHERE user_id = ? ORDER BY first_day", String.class, hiker.getId()))
                .containsExactly("CONFIRMED", "CANCELLED");
    }

    private HttpResult book(String token, UUID key, LocalDate first, LocalDate last, int skiers) {
        return call(HttpMethod.POST, "/api/v1/ski-passes", token, body(first, last, skiers), Map.of("Idempotency-Key", key.toString()));
    }

    private String body(LocalDate first, LocalDate last, int skiers) {
        return "{\"resortId\":\"%s\",\"firstDay\":\"%s\",\"lastDay\":\"%s\",\"skiers\":%d}".formatted(resortId, first, last, skiers);
    }

    private HttpResult delete(String id) {
        return call(HttpMethod.DELETE, "/api/v1/ski-passes/" + id, token, null);
    }

    private int count() {
        return jdbcTemplate.queryForObject("SELECT count(*) FROM ski_pass_bookings", Integer.class);
    }
}
