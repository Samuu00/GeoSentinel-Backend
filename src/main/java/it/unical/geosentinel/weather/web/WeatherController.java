// Rotte pubbliche del meteo per l'app, sotto /api/v1/weather. Restano no-store e senza ETag: la richiesta della zona
// contiene la posizione dell'utente.
package it.unical.geosentinel.weather.web;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import it.unical.geosentinel.weather.application.WeatherService;
import it.unical.geosentinel.weather.web.dto.WeatherDtos.LocalWeatherResponse;
import it.unical.geosentinel.weather.web.dto.WeatherDtos.TrailWeatherRiskResponse;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/**
 * Meteo della zona e rischio sui sentieri. Dati: Open-Meteo.com (CC BY 4.0).
 */
@RestController
@RequestMapping("/api/v1/weather")
@Tag(name = "Weather", description = "Local weather and weather risk on trails (data: Open-Meteo.com, CC BY 4.0)")
public class WeatherController {
    private final WeatherService weatherService;

    public WeatherController(WeatherService weatherService) {
        this.weatherService = weatherService;
    }

    /**
     * @param lat latitudine dell'utente
     * @param lon longitudine dell'utente
     * @return 200 con l'ora in corso; 404 senza dati recenti entro 50 km
     */
    @GetMapping
    @Operation(operationId = "getLocalWeather",
            summary = "Current-hour weather of the nearest forecast cell within 50 km; 404 without data newer than 6 hours")
    public LocalWeatherResponse local(
            @RequestParam("lat") @DecimalMin("-90") @DecimalMax("90") double lat,
            @RequestParam("lon") @DecimalMin("-180") @DecimalMax("180") double lon
    ) {
        return LocalWeatherResponse.from(weatherService.localWeather(lat, lon));
    }

    /**
     * @param trailId sentiero
     * @return 200 con oggi e domani; 404 senza dati recenti
     */
    @GetMapping("/trails/{trailId}")
    @Operation(operationId = "getTrailWeatherRisk",
            summary = "Weather risk on a trail for today and tomorrow (Europe/Rome); LOW means no relevant phenomena forecast, not safe")
    public TrailWeatherRiskResponse trail(@PathVariable UUID trailId) {
        return TrailWeatherRiskResponse.from(weatherService.trailForecast(trailId));
    }
}
