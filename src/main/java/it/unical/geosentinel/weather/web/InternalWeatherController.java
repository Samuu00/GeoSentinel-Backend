// Rotte interne usate solo dal worker meteo, sotto /api/v1/internal/weather. Le protegge il token di servizio (InternalApiSecurityConfig)
package it.unical.geosentinel.weather.web;

import io.swagger.v3.oas.annotations.Hidden;
import it.unical.geosentinel.trail.application.dto.TrailCommands.TrailSamplePoints;
import it.unical.geosentinel.weather.application.WeatherService;
import it.unical.geosentinel.weather.application.dto.WeatherData.Snapshot;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * Contratto con il worker.
 */
@Hidden
@RestController
@RequestMapping("/api/v1/internal/weather")
public class InternalWeatherController {
    private final WeatherService weatherService;

    public InternalWeatherController(WeatherService weatherService) {
        this.weatherService = weatherService;
    }

    /**
     * @return inizio, metà e fine di ogni sentiero
     */
    @GetMapping("/targets")
    public List<TrailSamplePoints> targets() {
        return weatherService.targets();
    }

    /**
     * Upsert dello snapshot: ripeterlo non crea doppioni.
     *
     * @param snapshot celle e rischi
     * @return 204
     */
    @PutMapping("/snapshot")
    public ResponseEntity<Void> saveSnapshot(@Valid @RequestBody Snapshot snapshot) {
        weatherService.saveSnapshot(snapshot);
        return ResponseEntity.noContent().build();
    }
}
