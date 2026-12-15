// Meteo della zona e rischio sui sentieri: riceve lo snapshot del worker e risponde all'app con dati recenti.
package it.unical.geosentinel.weather.application;

import it.unical.geosentinel.shared.domain.exception.ResourceNotFoundException;
import it.unical.geosentinel.trail.application.TrailService;
import it.unical.geosentinel.trail.application.dto.TrailCommands.TrailSamplePoints;
import it.unical.geosentinel.weather.application.dto.WeatherData.Cell;
import it.unical.geosentinel.weather.application.dto.WeatherData.DayRisk;
import it.unical.geosentinel.weather.application.dto.WeatherData.Hour;
import it.unical.geosentinel.weather.application.dto.WeatherData.LocalWeather;
import it.unical.geosentinel.weather.application.dto.WeatherData.Snapshot;
import it.unical.geosentinel.weather.application.dto.WeatherData.TrailForecast;
import it.unical.geosentinel.weather.application.dto.WeatherData.TrailRisk;
import it.unical.geosentinel.weather.infrastructure.persistence.WeatherRepository;
import it.unical.geosentinel.weather.infrastructure.persistence.WeatherRepository.RiskRow;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

/**
 * "Oggi" e "ora in corso" sono quelli di Europe/Rome, come le ore di Open-Meteo. Un dato più vecchio di
 * {@link #MAX_AGE} non si restituisce: meglio nessun meteo che uno vecchio.
 */
@Service
public class WeatherService {
    static final ZoneId ZONE = ZoneId.of("Europe/Rome");
    static final Duration MAX_AGE = Duration.ofHours(6);
    static final double MAX_DISTANCE_METERS = 50_000;
    private static final DateTimeFormatter HOUR_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm");

    private final WeatherRepository weatherRepository;
    private final TrailService trailService;
    private final JsonMapper jsonMapper;
    private final Clock clock;

    public WeatherService(WeatherRepository weatherRepository, TrailService trailService, JsonMapper jsonMapper, Clock clock) {
        this.weatherRepository = weatherRepository;
        this.trailService = trailService;
        this.jsonMapper = jsonMapper;
        this.clock = clock;
    }

    /**
     * @return inizio, metà e fine di ogni sentiero
     */
    public List<TrailSamplePoints> targets() {
        return trailService.samplePoints();
    }

    /**
     * Salva lo snapshot del worker in una transazione: ripeterlo sostituisce le righe senza doppioni. I giorni
     * passati si cancellano.
     *
     * @param snapshot celle e rischi dei sentieri
     */
    @Transactional
    public void saveSnapshot(Snapshot snapshot) {
        Instant now = clock.instant();
        for (Cell cell : snapshot.cells()) {
            weatherRepository.upsertCell(cell.lat(), cell.lon(), now, jsonMapper.writeValueAsString(cell.hours()));
        }
        for (TrailRisk trail : snapshot.trails()) {
            for (DayRisk day : trail.days()) {
                weatherRepository.upsertTrailRisk(trail.trailId(), day.date(), day.level(), day.reasons(), now);
            }
        }
        weatherRepository.deleteTrailRisksBefore(LocalDate.now(clock.withZone(ZONE)));
    }

    /**
     * Meteo dell'ora in corso nella cella recente più vicina. La posizione non si salva né si scrive nei log.
     *
     * @param lat latitudine dell'utente
     * @param lon longitudine dell'utente
     * @return l'ora in corso
     * @throws ResourceNotFoundException se non c'è una cella recente entro 50 km o manca l'ora in corso
     */
    @Transactional(readOnly = true)
    public LocalWeather localWeather(double lat, double lon) {
        Instant now = clock.instant();
        WeatherRepository.CellRow cell = weatherRepository
                .findNearestCell(lat, lon, MAX_DISTANCE_METERS, now.minus(MAX_AGE))
                .orElseThrow(() -> new ResourceNotFoundException("No recent weather data near this position"));
        String currentHour = LocalDateTime.ofInstant(now, ZONE).truncatedTo(ChronoUnit.HOURS).format(HOUR_FORMAT);
        return Arrays.stream(jsonMapper.readValue(cell.hoursJson(), Hour[].class))
                .filter(hour -> hour.time().equals(currentHour))
                .findFirst()
                .map(hour -> new LocalWeather(cell.computedAt(), hour))
                .orElseThrow(() -> new ResourceNotFoundException("No recent weather data near this position"));
    }

    /**
     * Rischio di oggi e domani su un sentiero.
     *
     * @param trailId sentiero
     * @return i giorni con un dato recente
     * @throws ResourceNotFoundException se il sentiero non ha dati recenti (o non esiste)
     */
    @Transactional(readOnly = true)
    public TrailForecast trailForecast(UUID trailId) {
        Instant now = clock.instant();
        LocalDate today = LocalDate.ofInstant(now, ZONE);
        List<RiskRow> rows = weatherRepository.findTrailRisks(trailId, today, today.plusDays(1), now.minus(MAX_AGE));
        if (rows.isEmpty()) {
            throw new ResourceNotFoundException("No recent weather risk for this trail");
        }
        Instant oldest = rows.stream().map(RiskRow::computedAt).min(Comparator.naturalOrder()).orElseThrow();
        return new TrailForecast(oldest, rows.stream()
                .map(row -> new DayRisk(row.day(), row.level(), row.reasons()))
                .toList());
    }
}
