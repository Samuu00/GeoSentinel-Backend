// Dati scambiati con il worker meteo e viste restituite dal service all'app.
package it.unical.geosentinel.weather.application.dto;

import it.unical.geosentinel.weather.domain.RiskReason;
import it.unical.geosentinel.weather.domain.WeatherRisk;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Contenitore dei record della feature meteo. I tetti con {@code @Size} limitano quanto può scrivere anche un
 * worker con il token giusto ma impazzito.
 */
public final class WeatherData {
    private WeatherData() {}

    /**
     * Previsione di un'ora, come la manda il worker.
     *
     * @param time        ora locale di Europe/Rome senza offset, {@code yyyy-MM-ddTHH:mm} (formato di Open-Meteo)
     * @param temperature temperatura a 2 m, in °C
     * @param windSpeed   vento a 10 m, in km/h
     * @param windGust    raffiche a 10 m, in km/h
     * @param snowfall    neve caduta nell'ora, in cm
     * @param weatherCode codice WMO del tempo
     */
    public record Hour(@NotNull @Pattern(regexp = "\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}") String time,
                       double temperature, double windSpeed, double windGust, double snowfall, int weatherCode) {}

    /**
     * Previsioni orarie di una cella di 0,1°.
     *
     * @param lat   latitudine del centro della cella
     * @param lon   longitudine del centro della cella
     * @param hours le ore, al massimo una settimana
     */
    public record Cell(@DecimalMin("-90") @DecimalMax("90") double lat,
                       @DecimalMin("-180") @DecimalMax("180") double lon,
                       @NotEmpty @Size(max = 168) List<@NotNull @Valid Hour> hours) {}

    /**
     * Rischio di un giorno.
     *
     * @param date    giorno in Europe/Rome
     * @param level   livello
     * @param reasons motivi, vuoto se il livello è basso
     */
    public record DayRisk(@NotNull LocalDate date, @NotNull WeatherRisk level,
                          @NotNull @Size(max = 4) List<@NotNull RiskReason> reasons) {}

    /**
     * Rischio di un sentiero nei giorni previsti.
     *
     * @param trailId sentiero
     * @param days    giorni
     */
    public record TrailRisk(@NotNull UUID trailId, @NotNull @Size(max = 16) List<@NotNull @Valid DayRisk> days) {}

    /**
     * Risultato di un ciclo del worker. L'ora del calcolo non c'è: {@code computed_at} lo scrive il backend con il
     * suo orologio, così un worker con l'orologio avanti non rende i dati eterni.
     *
     * @param cells  celle con le previsioni
     * @param trails rischio dei sentieri
     */
    public record Snapshot(@NotNull @Size(max = 10_000) List<@NotNull @Valid Cell> cells,
                           @NotNull @Size(max = 100_000) List<@NotNull @Valid TrailRisk> trails) {}

    /**
     * Meteo dell'ora in corso nella cella più vicina.
     *
     * @param computedAt quando il backend ha ricevuto il dato
     * @param hour       l'ora in corso
     */
    public record LocalWeather(Instant computedAt, Hour hour) {}

    /**
     * Rischio di oggi e domani su un sentiero.
     *
     * @param computedAt il più vecchio dei giorni restituiti
     * @param days       oggi e domani, quelli presenti
     */
    public record TrailForecast(Instant computedAt, List<DayRisk> days) {}
}
