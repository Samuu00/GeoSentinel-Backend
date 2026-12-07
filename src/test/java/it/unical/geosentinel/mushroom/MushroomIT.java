// Test di integrazione dei funghi: catalogo pubblico con ETag, visibilità dei posti, oscuramento del gestore,
// limite giornaliero (anche con richieste simultanee) e cancellazione dell'account.
package it.unical.geosentinel.mushroom;

import it.unical.geosentinel.identity.domain.Role;
import it.unical.geosentinel.identity.domain.User;
import it.unical.geosentinel.mushroom.application.MushroomSeasonService;
import it.unical.geosentinel.support.AbstractIntegrationTest;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import tools.jackson.databind.JsonNode;

import java.time.LocalDate;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Verifica i checkpoint di M13 con richieste HTTP reali.
 */
class MushroomIT extends AbstractIntegrationTest {
    private static final String SPOTS = "/api/v1/mushroom-spots";
    private final LocalDate today = LocalDate.now(MushroomSeasonService.ZONE);

    private User owner;
    private String ownerToken;
    private String otherToken;

    @BeforeEach
    void setUp() {
        owner = createUser(Role.HIKER);
        ownerToken = tokenFor(owner);
        otherToken = obtainToken(Role.HIKER);
    }

    /** Catalogo senza token, con ETag e no-cache; le specie hanno sempre la fonte. Il resto di /mushrooms resta chiuso. */
    @Test
    void catalogueIsPublicWithEtag() {
        HttpResult species = call(HttpMethod.GET, "/api/v1/mushrooms/species", null, null);
        assertThat(species.status()).isEqualTo(200);
        assertThat(species.headers().getCacheControl()).isEqualTo("no-cache");
        JsonNode all = json(species.body());
        assertThat(all.size()).isEqualTo(11);
        for (JsonNode s : all) {
            assertThat(s.get("source").asString()).isNotBlank();
            assertThat(s.get("lookalikeCodes").isArray()).isTrue();
        }
        String etag = species.headers().getETag();
        assertThat(etag).startsWith("W/");
        assertThat(call(HttpMethod.GET, "/api/v1/mushrooms/species", null, null, Map.of("If-None-Match", etag)).status()).isEqualTo(304);

        // Dicembre: le specie a cavallo d'anno (settembre → gennaio) ci sono, quelle che finiscono a novembre no
        JsonNode december = json(call(HttpMethod.GET, "/api/v1/mushrooms/season?date=2026-12-10&altitude=1200", null, null).body());
        List<String> codes = new java.util.ArrayList<>();
        december.forEach(n -> codes.add(n.get("code").asString()));
        assertThat(codes).contains("hygrophorus-russula", "boletus-edulis").doesNotContain("amanita-phalloides");
        assertThat(call(HttpMethod.GET, "/api/v1/mushrooms/season?altitude=6000", null, null).status()).isEqualTo(400);

        assertThat(call(HttpMethod.GET, "/api/v1/mushrooms/identify", null, null).status()).isEqualTo(401);
        assertThat(call(HttpMethod.GET, SPOTS + "/nearby?lon=16.5&lat=39.3", null, null).status()).isEqualTo(401);
    }

    /** Privato: solo il proprietario lo vede (lista vicina e per id). Pubblico: anche gli altri. Mai l'autore nel JSON. */
    @Test
    void privateAndPublicVisibility() {
        HttpResult created = create(ownerToken, "PRIVATE", "boletus-edulis", today);
        assertThat(created.status()).isEqualTo(201);
        assertThat(created.headers().getLocation()).isNotNull();
        assertThat(created.headers().getCacheControl()).contains("no-store");
        JsonNode spot = json(created.body());
        String id = spot.get("id").asString();
        assertThat(spot.get("mine").asBoolean()).isTrue();
        assertThat(spot.get("hidden").asBoolean()).isFalse();
        assertThat(spot.has("reporterId")).isFalse();
        assertThat(created.body()).doesNotContain(owner.getId().toString());

        assertThat(nearby(otherToken).size()).isZero();
        assertThat(call(HttpMethod.GET, SPOTS + "/" + id, otherToken, null).status()).isEqualTo(404);
        assertThat(nearby(ownerToken).size()).isEqualTo(1);

        assertThat(visibility(ownerToken, id, "PUBLIC").status()).isEqualTo(200);
        JsonNode seen = nearby(otherToken);
        assertThat(seen.size()).isEqualTo(1);
        assertThat(seen.get(0).get("mine").asBoolean()).isFalse();
        assertThat(call(HttpMethod.GET, SPOTS + "/" + id, otherToken, null).status()).isEqualTo(200);

        // Solo il proprietario cambia la visibilità o cancella (404, non 403: non si rivela nulla)
        assertThat(visibility(otherToken, id, "PRIVATE").status()).isEqualTo(404);
        assertThat(call(HttpMethod.DELETE, SPOTS + "/" + id, otherToken, null).status()).isEqualTo(404);
        assertThat(call(HttpMethod.DELETE, SPOTS + "/" + id, obtainToken(Role.ADMIN), null).status()).isEqualTo(204);
        assertThat(call(HttpMethod.GET, SPOTS + "/" + id, ownerToken, null).status()).isEqualTo(404);
    }

    /** Il gestore nasconde un posto pubblico: sparisce per gli altri, resta per il proprietario anche se lo rimette pubblico. */
    @Test
    void managerHidesPublicSpot() {
        String manager = obtainToken(Role.PARK_MANAGER);
        String privateId = json(create(ownerToken, "PRIVATE", null, today).body()).get("id").asString();
        String publicId = json(create(ownerToken, "PUBLIC", null, today).body()).get("id").asString();

        assertThat(call(HttpMethod.POST, SPOTS + "/" + privateId + "/hide", manager, null).status()).isEqualTo(404);
        assertThat(call(HttpMethod.POST, SPOTS + "/" + publicId + "/hide", otherToken, null).status()).isEqualTo(403);
        HttpResult hidden = call(HttpMethod.POST, SPOTS + "/" + publicId + "/hide", manager, null);
        assertThat(hidden.status()).isEqualTo(200);
        assertThat(json(hidden.body()).get("hidden").asBoolean()).isTrue();
        assertThat(call(HttpMethod.POST, SPOTS + "/" + publicId + "/hide", manager, null).status()).isEqualTo(200);

        assertThat(nearby(otherToken).size()).isZero();
        assertThat(call(HttpMethod.GET, SPOTS + "/" + publicId, otherToken, null).status()).isEqualTo(404);
        JsonNode mine = json(call(HttpMethod.GET, SPOTS + "/mine", ownerToken, null).body()).get("content");
        assertThat(mine.size()).isEqualTo(2);

        // Privato e poi di nuovo pubblico: la decisione del gestore resta
        assertThat(visibility(ownerToken, publicId, "PRIVATE").status()).isEqualTo(200);
        JsonNode again = json(visibility(ownerToken, publicId, "PUBLIC").body());
        assertThat(again.get("hidden").asBoolean()).isTrue();
        assertThat(call(HttpMethod.GET, SPOTS + "/" + publicId, otherToken, null).status()).isEqualTo(404);
    }

    /** Data nel futuro, specie sconosciuta, nota troppo lunga, sort non ammesso. */
    @Test
    void validation() {
        assertThat(create(ownerToken, "PUBLIC", null, today.plusDays(1)).status()).isEqualTo(422);
        assertThat(create(ownerToken, "PUBLIC", "fungo-inventato", today).status()).isEqualTo(422);
        assertThat(create(ownerToken, "PUBLIC", null, LocalDate.of(1999, 12, 31)).status()).isEqualTo(422);
        String nul = """
                {"location":{"lat":39.3,"lon":16.5},"foundOn":"%s","note":"a\\u0000b","visibility":"PUBLIC"}
                """.formatted(today);
        HttpResult nulResult = call(HttpMethod.POST, SPOTS, ownerToken, nul);
        assertThat(nulResult.status()).isEqualTo(400);
        assertThat(nulResult.body()).contains("NUL characters");
        String longNote = "x".repeat(501);
        String body = """
                {"location":{"lat":39.3,"lon":16.5},"foundOn":"%s","note":"%s","visibility":"PUBLIC"}
                """.formatted(today, longNote);
        assertThat(call(HttpMethod.POST, SPOTS, ownerToken, body).status()).isEqualTo(400);
        assertThat(call(HttpMethod.GET, SPOTS + "/mine?sort=note", ownerToken, null).status()).isEqualTo(400);
    }

    /** Il 31° posto del giorno riceve 429 con Retry-After; un altro utente no. */
    @Test
    void thirtyFirstSpotOfTheDayIsRejected() {
        assumeNotAroundMidnight();
        setDailyCount(owner.getId(), 29);
        assertThat(create(ownerToken, "PRIVATE", null, today).status()).isEqualTo(201);
        HttpResult rejected = create(ownerToken, "PRIVATE", null, today);
        assertThat(rejected.status()).isEqualTo(429);
        assertThat(isProblemJson(rejected)).isTrue();
        long retryAfter = Long.parseLong(rejected.headers().getFirst("Retry-After"));
        assertThat(retryAfter).isBetween(1L, 25L * 3600);
        assertThat(create(otherToken, "PRIVATE", null, today).status()).isEqualTo(201);
    }

    /** Con 25 posti già creati, 10 richieste simultanee: l'upsert del contatore ne fa passare esattamente 5. */
    @Test
    void dailyLimitHoldsUnderConcurrency() throws Exception {
        assumeNotAroundMidnight();
        setDailyCount(owner.getId(), 25);
        List<Integer> statuses = runConcurrently(10, i -> create(ownerToken, "PRIVATE", null, today).status());
        assertThat(statuses).filteredOn(s -> s == 201).hasSize(5);
        assertThat(statuses).filteredOn(s -> s == 429).hasSize(5);
    }

    /** Il limite conta le creazioni: cancellare un posto non ne libera un altro. */
    @Test
    void deletingASpotDoesNotFreeTheDailyLimit() {
        assumeNotAroundMidnight();
        setDailyCount(owner.getId(), 29);
        String id = json(create(ownerToken, "PRIVATE", null, today).body()).get("id").asString();
        assertThat(call(HttpMethod.DELETE, SPOTS + "/" + id, ownerToken, null).status()).isEqualTo(204);
        assertThat(create(ownerToken, "PRIVATE", null, today).status()).isEqualTo(429);
    }

    /** Con l'account si cancellano tutti i posti, anche quelli pubblici. */
    @Test
    void deletingTheAccountDeletesSpots() {
        create(ownerToken, "PRIVATE", null, today);
        create(ownerToken, "PUBLIC", "amanita-caesarea", today);
        assertThat(call(HttpMethod.DELETE, "/api/v1/users/me", ownerToken, null).status()).isEqualTo(204);
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM mushroom_spots WHERE reporter_id = ?", Integer.class, owner.getId()))
                .isZero();
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM mushroom_spot_daily_counts WHERE user_id = ?", Integer.class, owner.getId()))
                .isZero();
        assertThat(nearby(otherToken).size()).isZero();
    }

    private HttpResult create(String token, String visibility, String species, LocalDate foundOn) {
        String speciesJson = species == null ? "null" : "\"" + species + "\"";
        String body = """
                {"location":{"lat":39.3,"lon":16.5},"speciesCode":%s,"foundOn":"%s","note":" sotto il castagno ","visibility":"%s"}
                """.formatted(speciesJson, foundOn, visibility);
        return call(HttpMethod.POST, SPOTS, token, body);
    }

    private HttpResult visibility(String token, String id, String visibility) {
        return call(HttpMethod.PATCH, SPOTS + "/" + id + "/visibility", token, "{\"visibility\":\"" + visibility + "\"}");
    }

    private JsonNode nearby(String token) {
        HttpResult result = call(HttpMethod.GET, SPOTS + "/nearby?lon=16.5&lat=39.3&radius=1000", token, null);
        assertThat(result.status()).isEqualTo(200);
        return json(result.body());
    }

    /** Creazioni di oggi scritte direttamente nel contatore, per arrivare vicino al limite senza 30 richieste HTTP. */
    private void setDailyCount(UUID userId, int created) {
        jdbcTemplate.update("INSERT INTO mushroom_spot_daily_counts (user_id, day, created) VALUES (?, ?, ?)", userId, today, created);
    }

    /** Vicino alla mezzanotte di Roma il giorno del test e quello del service potrebbero non coincidere. */
    private static void assumeNotAroundMidnight() {
        ZonedDateTime now = ZonedDateTime.now(MushroomSeasonService.ZONE);
        Assumptions.assumeFalse(now.getHour() == 23 && now.getMinute() == 59, "too close to midnight in Europe/Rome");
    }
}
