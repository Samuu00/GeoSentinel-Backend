// Test di integrazione del meteo (M15): rotte interne del worker protette dal token di servizio e rotte dell'app.
package it.unical.geosentinel.weather;

import it.unical.geosentinel.identity.domain.Role;
import it.unical.geosentinel.support.AbstractIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import tools.jackson.databind.JsonNode;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class WeatherIT extends AbstractIntegrationTest {
    private static final String TOKEN = "weather-test-token-00000000000000000000";
    private static final Map<String, String> AUTH = Map.of("X-Service-Token", TOKEN);
    private static final ZoneId ROME = ZoneId.of("Europe/Rome");

    private static String currentHour() {
        return LocalDateTime.now(ROME).truncatedTo(ChronoUnit.HOURS).toString();
    }

    /** Snapshot con una cella a (39.3, 16.4), l'ora in corso con raffiche a {@code gust} e un giorno di rischio. */
    private static String snapshot(UUID trailId, int gust, String level) {
        return """
                {"cells":[{"lat":39.300000000000004,"lon":16.4,"hours":[
                    {"time":"%s","temperature":4.5,"windSpeed":20,"windGust":%d,"snowfall":0,"weatherCode":3}]}],
                 "trails":[{"trailId":"%s","days":[{"date":"%s","level":"%s","reasons":["WIND"]}]}]}
                """.formatted(currentHour(), gust, trailId, LocalDate.now(ROME), level);
    }

    @Test
    void internalRoutesNeedTheServiceTokenAndNotAJwt() {
        assertThat(call(HttpMethod.GET, "/api/v1/internal/weather/targets", null, null).status()).isEqualTo(401);
        assertThat(call(HttpMethod.GET, "/api/v1/internal/weather/targets", null, null,
                Map.of("X-Service-Token", TOKEN.replace('0', '1'))).status()).isEqualTo(401);
        HttpResult withJwt = call(HttpMethod.GET, "/api/v1/internal/weather/targets", obtainToken(Role.ADMIN), null);
        assertThat(withJwt.status()).isEqualTo(401);
        assertThat(isProblemJson(withJwt)).isTrue();
        // Senza token anche la PUT è rifiutata prima di leggere il corpo
        assertThat(call(HttpMethod.PUT, "/api/v1/internal/weather/snapshot", null, "{}").status()).isEqualTo(401);
    }

    @Test
    void targetsAreStartMiddleAndEndWithLatAndLonInTheRightOrder() {
        UUID trailId = insertTrail("Meteo", "LINESTRING(16.40 39.30, 16.50 39.30)");
        HttpResult result = call(HttpMethod.GET, "/api/v1/internal/weather/targets", null, null, AUTH);

        assertThat(result.status()).isEqualTo(200);
        JsonNode target = json(result.body()).get(0);
        assertThat(target.get("trailId").asString()).isEqualTo(trailId.toString());
        assertThat(target.get("points")).hasSize(3);
        assertThat(target.get("points").get(0).get("lat").asDouble()).isEqualTo(39.30);
        assertThat(target.get("points").get(0).get("lon").asDouble()).isEqualTo(16.40);
        assertThat(target.get("points").get(1).get("lon").asDouble()).isCloseTo(16.45, org.assertj.core.data.Offset.offset(1e-9));
        assertThat(target.get("points").get(2).get("lon").asDouble()).isEqualTo(16.50);
    }

    @Test
    void repeatedSnapshotReplacesRowsAndUnknownTrailsAreIgnored() {
        UUID trailId = insertTrail("Meteo", "LINESTRING(16.40 39.30, 16.50 39.30)");
        assertThat(call(HttpMethod.PUT, "/api/v1/internal/weather/snapshot", null, snapshot(trailId, 30, "LOW"), AUTH).status()).isEqualTo(204);
        assertThat(call(HttpMethod.PUT, "/api/v1/internal/weather/snapshot", null, snapshot(trailId, 80, "HIGH"), AUTH).status()).isEqualTo(204);
        // Sentiero cancellato tra la lettura dei punti e lo snapshot: ignorato, niente errore sulla chiave esterna
        assertThat(call(HttpMethod.PUT, "/api/v1/internal/weather/snapshot", null, snapshot(UUID.randomUUID(), 80, "HIGH"), AUTH).status()).isEqualTo(204);

        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM weather_cells", Integer.class)).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM trail_weather_risks", Integer.class)).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject("SELECT lat::text FROM weather_cells", String.class)).isEqualTo("39.3");

        HttpResult local = call(HttpMethod.GET, "/api/v1/weather?lat=39.31&lon=16.42", null, null);
        assertThat(local.status()).isEqualTo(200);
        assertThat(json(local.body()).get("windGust").asDouble()).isEqualTo(80);
        assertThat(json(local.body()).get("time").asString()).isEqualTo(currentHour());
        assertThat(local.headers().getCacheControl()).contains("no-store");
        assertThat(local.headers().getETag()).isNull();

        HttpResult risk = call(HttpMethod.GET, "/api/v1/weather/trails/" + trailId, null, null);
        assertThat(risk.status()).isEqualTo(200);
        assertThat(json(risk.body()).get("days").get(0).get("level").asString()).isEqualTo("HIGH");
        assertThat(json(risk.body()).get("days").get(0).get("reasons").get(0).asString()).isEqualTo("WIND");
    }

    @Test
    void farAwayOrStaleDataIsNotReturned() {
        UUID trailId = insertTrail("Meteo", "LINESTRING(16.40 39.30, 16.50 39.30)");
        call(HttpMethod.PUT, "/api/v1/internal/weather/snapshot", null, snapshot(trailId, 30, "LOW"), AUTH);

        // Roma è a circa 400 km dalla cella
        assertThat(call(HttpMethod.GET, "/api/v1/weather?lat=41.9&lon=12.5", null, null).status()).isEqualTo(404);

        jdbcTemplate.update("UPDATE weather_cells SET computed_at = now() - interval '7 hours'");
        jdbcTemplate.update("UPDATE trail_weather_risks SET computed_at = now() - interval '7 hours'");
        assertThat(call(HttpMethod.GET, "/api/v1/weather?lat=39.31&lon=16.42", null, null).status()).isEqualTo(404);
        assertThat(call(HttpMethod.GET, "/api/v1/weather/trails/" + trailId, null, null).status()).isEqualTo(404);
    }

    @Test
    void invalidInputIsRejected() {
        assertThat(call(HttpMethod.GET, "/api/v1/weather?lat=200&lon=16.4", null, null).status()).isEqualTo(400);
        assertThat(call(HttpMethod.PUT, "/api/v1/internal/weather/snapshot", null,
                "{\"cells\":[{\"lat\":39.3,\"lon\":16.4,\"hours\":[]}],\"trails\":[]}", AUTH).status()).isEqualTo(400);
        assertThat(call(HttpMethod.PUT, "/api/v1/internal/weather/snapshot", null,
                "{\"cells\":[],\"trails\":[{\"trailId\":\"%s\",\"days\":[{\"date\":\"2026-12-15\",\"level\":\"EXTREME\",\"reasons\":[]}]}]}"
                        .formatted(UUID.randomUUID()), AUTH).status()).isEqualTo(400);
    }
}
