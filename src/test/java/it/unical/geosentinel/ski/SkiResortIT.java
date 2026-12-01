// Test di integrazione degli impianti sciistici: lettura pubblica con ETag, disponibilità e impostazioni del gestore.
package it.unical.geosentinel.ski;

import it.unical.geosentinel.identity.domain.Role;
import it.unical.geosentinel.identity.domain.User;
import it.unical.geosentinel.ski.domain.SkiResort;
import it.unical.geosentinel.support.AbstractIntegrationTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import tools.jackson.databind.JsonNode;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Verifica catalogo pubblico, permessi e lock ottimistico degli impianti.
 */
class SkiResortIT extends AbstractIntegrationTest {
    private final LocalDate today = LocalDate.now(SkiResort.ZONE);
    private UUID resortId;
    private String manager;

    /** Un impianto aperto tutto l'anno, 20 € al giorno e 10 posti. */
    @BeforeEach
    void setUp() {
        User owner = createUser(Role.PARK_MANAGER);
        manager = tokenFor(owner);
        resortId = insertSkiResort(owner.getId(), 10, 2000);
    }

    /** Senza token: stato, area e versione; 304 con lo stesso ETag, 200 dopo un cambio del gestore. */
    @Test
    void publicReadWithEtag() {
        HttpResult first = call(HttpMethod.GET, resort(), null, null);
        JsonNode body = json(first.body());
        assertThat(first.status()).isEqualTo(200);
        assertThat(body.get("status").asString()).isEqualTo("OPEN");
        assertThat(body.get("statusReason").asString()).isEqualTo("SEASON");
        assertThat(body.at("/area/type").asString()).isEqualTo("Polygon");
        assertThat(body.at("/area/coordinates/0/0/0").asDouble()).isEqualTo(16.40);
        assertThat(body.get("overrideUntil").isNull()).isTrue();
        assertThat(first.headers().getCacheControl()).isEqualTo("no-cache");
        String etag = first.headers().getETag();
        assertThat(etag).startsWith("W/");
        assertThat(call(HttpMethod.GET, resort(), null, null, Map.of("If-None-Match", etag)).status()).isEqualTo(304);

        assertThat(override(manager, 0, "CLOSED", today).status()).isEqualTo(200);
        HttpResult changed = call(HttpMethod.GET, resort(), null, null, Map.of("If-None-Match", etag));
        assertThat(changed.status()).isEqualTo(200);
        assertThat(json(changed.body()).get("statusReason").asString()).isEqualTo("MANAGER");
        assertThat(json(changed.body()).get("overrideUntil").asString()).isEqualTo(today.toString());

        // L'ETag è del corpo: cambia anche se cambia solo lo stato calcolato, senza una nuova versione.
        jdbcTemplate.update("UPDATE ski_resorts SET override_until = ?", today.minusDays(1));
        JsonNode expired = json(call(HttpMethod.GET, resort(), null, null, Map.of("If-None-Match", changed.headers().getETag())).body());
        assertThat(expired.get("status").asString()).isEqualTo("OPEN");
        assertThat(expired.get("overrideUntil").isNull()).isTrue();
        assertThat(call(HttpMethod.GET, "/api/v1/ski-resorts/" + UUID.randomUUID(), null, null).status()).isEqualTo(404);
    }

    /** Vicini entro il raggio, dal più vicino; parametri fuori limite → 400. */
    @Test
    void nearby() {
        JsonNode near = json(call(HttpMethod.GET, "/api/v1/ski-resorts/nearby?lon=16.45&lat=39.28&radius=5000", null, null).body());
        assertThat(near.size()).isEqualTo(1);
        assertThat(json(call(HttpMethod.GET, "/api/v1/ski-resorts/nearby?lon=12&lat=42", null, null).body()).size()).isZero();
        assertThat(call(HttpMethod.GET, "/api/v1/ski-resorts/nearby?lon=16&lat=39&radius=50001", null, null).status()).isEqualTo(400);
        assertThat(call(HttpMethod.GET, "/api/v1/ski-resorts/nearby?lon=16&lat=99", null, null).status()).isEqualTo(400);
    }

    /** Pubblica ma mai in cache; giorni in ordine, posti e totale; intervalli sbagliati → 422. */
    @Test
    void availability() {
        insertPass(today.plusDays(1), today.plusDays(2), 4, "CONFIRMED");
        insertPass(today.plusDays(2), today.plusDays(2), 1, "PENDING_PAYMENT");
        insertPass(today.plusDays(2), today.plusDays(2), 5, "CANCELLED");
        override(manager, 0, "CLOSED", today);

        HttpResult result = availability(today, today.plusDays(3), 2);
        assertThat(result.status()).isEqualTo(200);
        assertThat(result.headers().getCacheControl()).contains("no-store");
        assertThat(result.headers().getETag()).isNull();
        JsonNode body = json(result.body());
        assertThat(body.get("totalPriceCents").asInt()).isEqualTo(16_000);
        assertThat(List.of(0, 1, 2, 3).stream().map(i -> body.at("/days/" + i + "/availablePasses").asInt()))
                .containsExactly(10, 6, 5, 10);
        assertThat(body.at("/days/0/open").asBoolean()).isFalse();
        assertThat(body.at("/days/1/open").asBoolean()).isTrue();
        assertThat(body.at("/days/0/date").asString()).isEqualTo(today.toString());

        assertThat(availability(today, today.plusDays(30), 1).status()).isEqualTo(200);
        assertThat(availability(today, today.plusDays(31), 1).status()).isEqualTo(422);
        assertThat(availability(today.minusDays(1), today, 1).status()).isEqualTo(422);
        assertThat(availability(today.plusDays(1), today, 1).status()).isEqualTo(422);
        assertThat(availability(today, LocalDate.of(9999, 1, 1), 1).status()).isEqualTo(422);
        assertThat(availability(today, today, 11).status()).isEqualTo(400);
        assertThat(call(HttpMethod.GET, resort() + "/availability?from=oggi&to=domani", null, null).status()).isEqualTo(400);
    }

    /** Solo il gestore dell'impianto o un ADMIN; anonimo 401, altri 403, anche senza un gestore. */
    @Test
    void onlyTheManagerOrAnAdminCanChange() {
        assertThat(override(null, 0, "CLOSED", today).status()).isEqualTo(401);
        assertThat(override(obtainToken(Role.HIKER), 0, "CLOSED", today).status()).isEqualTo(403);
        assertThat(override(obtainToken(Role.RESCUE_OPERATOR), 0, "CLOSED", today).status()).isEqualTo(403);
        assertThat(override(obtainToken(Role.PARK_MANAGER), 0, "CLOSED", today).status()).isEqualTo(403);
        assertThat(settings(obtainToken(Role.PARK_MANAGER), 0, "{}").status()).isEqualTo(403);
        jdbcTemplate.update("UPDATE ski_resorts SET manager_id = NULL");
        assertThat(override(manager, 0, "CLOSED", today).status()).isEqualTo(403);
        assertThat(override(obtainToken(Role.ADMIN), 0, "CLOSED", today).status()).isEqualTo(200);
    }

    /** Senza If-Match 428, con una versione vecchia 409; null toglie la decisione. */
    @Test
    void optimisticLock() {
        assertThat(call(HttpMethod.PUT, resort() + "/override", manager, "{}").status()).isEqualTo(428);
        JsonNode closed = json(override(manager, 0, "CLOSED", today).body());
        assertThat(closed.get("version").asLong()).isEqualTo(1);
        HttpResult stale = override(manager, 0, "OPEN", today);
        assertThat(stale.status()).isEqualTo(409);
        assertThat(json(stale.body()).get("type").asString()).endsWith("/concurrent-modification");
        assertThat(settings(manager, 0, "{}").status()).isEqualTo(409);
        HttpResult cleared = call(HttpMethod.PUT, resort() + "/override", manager, "{}", ifMatch(1));
        assertThat(json(cleared.body()).get("statusReason").asString()).isEqualTo("SEASON");
    }

    /** Override e impostazioni non valide: 400 o 422, mai 500. */
    @Test
    void invalidChanges() {
        assertThat(override(manager, 0, "UNKNOWN", today).status()).isEqualTo(422);
        assertThat(override(manager, 0, "OPEN", today.minusDays(1)).status()).isEqualTo(422);
        assertThat(override(manager, 0, "OPEN", LocalDate.of(9999, 1, 1)).status()).isEqualTo(422);
        assertThat(override(manager, 0, "MAYBE", today).status()).isEqualTo(400);
        for (String invalid : List.of("{\"seasonStart\":\"13-01\",\"seasonEnd\":\"03-31\"}", "{\"pricePerDayCents\":-1}",
                "{\"pricePerDayCents\":100001}", "{\"dailyCapacity\":0}", "{\"dailyCapacity\":1.5}")) {
            assertThat(settings(manager, 0, invalid).status()).as(invalid).isEqualTo(400);
        }
        assertThat(settings(manager, 0, "{\"seasonStart\":\"02-31\",\"seasonEnd\":\"03-31\"}").status()).isEqualTo(422);
        assertThat(settings(manager, 0, "{\"seasonStart\":\"12-01\"}").status()).isEqualTo(422);
    }

    /** La capienza non scende sotto i posti venduti nel giorno più pieno, ma si può togliere. */
    @Test
    void capacityCannotGoBelowSoldPasses() {
        insertPass(today.plusDays(1), today.plusDays(3), 4, "CONFIRMED");
        insertPass(today.plusDays(3), today.plusDays(4), 3, "PENDING_PAYMENT");
        HttpResult tooLow = settings(manager, 0, "{\"dailyCapacity\":6}");
        assertThat(tooLow.status()).isEqualTo(409);
        assertThat(json(tooLow.body()).get("type").asString()).endsWith("/capacity-exceeded");
        assertThat(settings(manager, 0, "{\"dailyCapacity\":7}").status()).isEqualTo(200);
        JsonNode cleared = json(settings(manager, 1, "{}").body());
        assertThat(cleared.get("dailyCapacity").isNull()).isTrue();
        assertThat(cleared.get("status").asString()).isEqualTo("UNKNOWN");
    }

    private String resort() {
        return "/api/v1/ski-resorts/" + resortId;
    }

    private HttpResult availability(LocalDate from, LocalDate to, int skiers) {
        return call(HttpMethod.GET, resort() + "/availability?from=" + from + "&to=" + to + "&skiers=" + skiers, null, null);
    }

    private HttpResult override(String token, long version, String status, LocalDate until) {
        return call(HttpMethod.PUT, resort() + "/override", token,
                "{\"status\":\"%s\",\"until\":\"%s\"}".formatted(status, until), ifMatch(version));
    }

    private HttpResult settings(String token, long version, String body) {
        return call(HttpMethod.PUT, resort() + "/settings", token, body, ifMatch(version));
    }

    private static Map<String, String> ifMatch(long version) {
        return Map.of("If-Match", "\"" + version + "\"");
    }

    private void insertPass(LocalDate first, LocalDate last, int skiers, String status) {
        jdbcTemplate.update("""
                INSERT INTO ski_pass_bookings (id, resort_id, user_id, first_day, last_day, skiers, status, idempotency_key)
                VALUES (gen_random_uuid(), ?, ?, ?, ?, ?, ?, gen_random_uuid())
                """, resortId, createUser(Role.HIKER).getId(), first, last, skiers, status);
    }
}
