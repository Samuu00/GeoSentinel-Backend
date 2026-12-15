// Accesso alle tabelle del meteo
package it.unical.geosentinel.weather.infrastructure.persistence;

import it.unical.geosentinel.weather.domain.RiskReason;
import it.unical.geosentinel.weather.domain.WeatherRisk;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Celle con le previsioni orarie e rischio giornaliero dei sentieri.
 */
@Repository
public class WeatherRepository {
    /** Riga di {@code weather_cells}: le ore restano JSON, le legge il service. */
    public record CellRow(Instant computedAt, String hoursJson) {}

    /** Riga di {@code trail_weather_risks}. */
    public record RiskRow(LocalDate day, WeatherRisk level, List<RiskReason> reasons, Instant computedAt) {}

    private final JdbcClient jdbc;

    public WeatherRepository(JdbcClient jdbc) { this.jdbc = jdbc; }

    /**
     * Inserisce o sostituisce una cella. Le coordinate si arrotondano a un decimale nella colonna
     * {@code numeric(4,1)}.
     */
    public void upsertCell(double lat, double lon, Instant computedAt, String hoursJson) {
        jdbc.sql("""
                INSERT INTO weather_cells (lat, lon, computed_at, hours) VALUES (:lat, :lon, :at, CAST(:hours AS jsonb))
                ON CONFLICT (lat, lon) DO UPDATE SET computed_at = EXCLUDED.computed_at, hours = EXCLUDED.hours
                """)
                .param("lat", lat).param("lon", lon).param("at", Timestamp.from(computedAt)).param("hours", hoursJson)
                .update();
    }

    /**
     * Inserisce o sostituisce il rischio di un giorno. Un sentiero cancellato dopo la lettura dei punti viene
     * ignorato invece di far fallire tutto lo snapshot sulla chiave esterna.
     */
    public void upsertTrailRisk(UUID trailId, LocalDate day, WeatherRisk level, List<RiskReason> reasons, Instant computedAt) {
        jdbc.sql("""
                INSERT INTO trail_weather_risks (trail_id, day, level, reasons, computed_at)
                SELECT :trailId, :day, :level, CAST(:reasons AS varchar(20)[]), :at
                WHERE EXISTS (SELECT 1 FROM trails WHERE id = :trailId)
                ON CONFLICT (trail_id, day) DO UPDATE
                    SET level = EXCLUDED.level, reasons = EXCLUDED.reasons, computed_at = EXCLUDED.computed_at
                """)
                .param("trailId", trailId).param("day", day).param("level", level.name())
                .param("reasons", reasons.stream().map(Enum::name).toArray(String[]::new))
                .param("at", Timestamp.from(computedAt))
                .update();
    }

    /** Cancella i giorni passati, che nessuna rotta restituisce più. */
    public void deleteTrailRisksBefore(LocalDate day) {
        jdbc.sql("DELETE FROM trail_weather_risks WHERE day < :day").param("day", day).update();
    }

    /**
     * Cella aggiornata dopo {@code freshSince} più vicina al punto, entro {@code maxMeters}.
     */
    // ponytail: scansione di tutta la tabella (poche centinaia di celle); con molte più celle servirebbe un indice GiST
    public Optional<CellRow> findNearestCell(double lat, double lon, double maxMeters, Instant freshSince) {
        return jdbc.sql("""
                SELECT computed_at, hours::text AS hours FROM weather_cells c
                CROSS JOIN LATERAL (SELECT ST_SetSRID(ST_MakePoint(c.lon, c.lat), 4326)::geography AS g) cell
                CROSS JOIN LATERAL (SELECT ST_SetSRID(ST_MakePoint(:lon, :lat), 4326)::geography AS g) here
                WHERE c.computed_at >= :fresh AND ST_DWithin(cell.g, here.g, :max)
                ORDER BY ST_Distance(cell.g, here.g)
                LIMIT 1
                """)
                .param("lat", lat).param("lon", lon).param("max", maxMeters).param("fresh", Timestamp.from(freshSince))
                .query((rs, n) -> new CellRow(rs.getTimestamp("computed_at").toInstant(), rs.getString("hours")))
                .optional();
    }

    /** Rischio dei giorni tra {@code from} e {@code to} compresi, aggiornato dopo {@code freshSince}. */
    public List<RiskRow> findTrailRisks(UUID trailId, LocalDate from, LocalDate to, Instant freshSince) {
        return jdbc.sql("""
                SELECT day, level, reasons, computed_at FROM trail_weather_risks
                WHERE trail_id = :trailId AND day BETWEEN :from AND :to AND computed_at >= :fresh
                ORDER BY day
                """)
                .param("trailId", trailId).param("from", from).param("to", to).param("fresh", Timestamp.from(freshSince))
                .query((rs, n) -> new RiskRow(
                        rs.getObject("day", LocalDate.class),
                        WeatherRisk.valueOf(rs.getString("level")),
                        Arrays.stream((String[]) rs.getArray("reasons").getArray()).map(RiskReason::valueOf).toList(),
                        rs.getTimestamp("computed_at").toInstant()))
                .list();
    }
}
