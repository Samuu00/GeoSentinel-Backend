// Risposte delle rotte meteo dell'app.
package it.unical.geosentinel.weather.web.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import it.unical.geosentinel.weather.application.dto.WeatherData.LocalWeather;
import it.unical.geosentinel.weather.application.dto.WeatherData.TrailForecast;
import it.unical.geosentinel.weather.domain.RiskReason;
import it.unical.geosentinel.weather.domain.WeatherRisk;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

/**
 * Contenitore delle risposte meteo.
 */
public final class WeatherDtos {
    private WeatherDtos() {}

    /**
     * Meteo dell'ora in corso nella zona.
     *
     * @param computedAt  quando il dato è arrivato al backend
     * @param time        ora locale di Europe/Rome, {@code yyyy-MM-ddTHH:mm}
     * @param temperature temperatura a 2 m, in °C
     * @param windSpeed   vento a 10 m, in km/h
     * @param windGust    raffiche a 10 m, in km/h
     * @param snowfall    neve nell'ora, in cm
     * @param weatherCode codice WMO del tempo
     */
    public record LocalWeatherResponse(
            @Schema(requiredMode = REQUIRED) Instant computedAt,
            @Schema(requiredMode = REQUIRED) String time,
            @Schema(requiredMode = REQUIRED) double temperature,
            @Schema(requiredMode = REQUIRED) double windSpeed,
            @Schema(requiredMode = REQUIRED) double windGust,
            @Schema(requiredMode = REQUIRED) double snowfall,
            @Schema(requiredMode = REQUIRED) int weatherCode) {
        public static LocalWeatherResponse from(LocalWeather weather) {
            var h = weather.hour();
            return new LocalWeatherResponse(weather.computedAt(), h.time(), h.temperature(), h.windSpeed(),
                    h.windGust(), h.snowfall(), h.weatherCode());
        }
    }

    /**
     * Rischio di un giorno. {@code LOW} non vuol dire "sicuro": nessun fenomeno rilevante previsto.
     *
     * @param date    giorno in Europe/Rome
     * @param level   livello
     * @param reasons motivi
     */
    public record WeatherRiskDayResponse(
            @Schema(requiredMode = REQUIRED) LocalDate date,
            @Schema(requiredMode = REQUIRED) WeatherRisk level,
            @Schema(requiredMode = REQUIRED) List<RiskReason> reasons) {}

    /**
     * Rischio meteo di oggi e domani su un sentiero.
     *
     * @param computedAt il più vecchio dei giorni restituiti
     * @param days       oggi e domani, quelli disponibili
     */
    public record TrailWeatherRiskResponse(
            @Schema(requiredMode = REQUIRED) Instant computedAt,
            @Schema(requiredMode = REQUIRED) List<WeatherRiskDayResponse> days) {
        public static TrailWeatherRiskResponse from(TrailForecast forecast) {
            return new TrailWeatherRiskResponse(forecast.computedAt(), forecast.days().stream()
                    .map(d -> new WeatherRiskDayResponse(d.date(), d.level(), d.reasons()))
                    .toList());
        }
    }
}
