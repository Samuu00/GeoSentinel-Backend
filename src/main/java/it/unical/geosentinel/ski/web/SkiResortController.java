// Controller REST degli impianti sciistici, sotto /api/v1/ski-resorts. Le GET sono pubbliche; le modifiche sono del
// gestore dell'impianto o di un ADMIN e richiedono If-Match con la versione letta nel corpo della risposta.
package it.unical.geosentinel.ski.web;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import it.unical.geosentinel.identity.infrastructure.security.CurrentUser;
import it.unical.geosentinel.shared.web.IfMatch;
import it.unical.geosentinel.ski.application.SkiResortService;
import it.unical.geosentinel.ski.web.dto.SkiDtos.SkiPassAvailabilityResponse;
import it.unical.geosentinel.ski.web.dto.SkiDtos.SkiResortOverrideRequest;
import it.unical.geosentinel.ski.web.dto.SkiDtos.SkiResortResponse;
import it.unical.geosentinel.ski.web.dto.SkiDtos.UpdateSkiResortSettingsRequest;
import it.unical.geosentinel.ski.web.dto.SkiMapper;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpHeaders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Espone gli impianti. La versione sta nel corpo e non nell'ETag: quello delle GET pubbliche è l'hash del corpo (vedi
 * {@code HttpCacheConfig}) e deve cambiare anche quando cambia solo lo stato calcolato per oggi.
 */
@RestController
@RequestMapping("/api/v1/ski-resorts")
@Tag(name = "Ski resorts", description = "Ski resorts, their indicative status and daily ski pass availability")
public class SkiResortController {
    private final SkiResortService skiResortService;
    private final SkiMapper skiMapper;
    private final CurrentUser currentUser;

    public SkiResortController(SkiResortService skiResortService, SkiMapper skiMapper, CurrentUser currentUser) {
        this.skiResortService = skiResortService;
        this.skiMapper = skiMapper;
        this.currentUser = currentUser;
    }

    /**
     * Impianti attorno a un punto, dal più vicino.
     *
     * @param lon    longitudine del centro
     * @param lat    latitudine del centro
     * @param radius raggio in metri, al massimo 50 km
     * @param limit  numero massimo di risultati, al massimo 50
     * @return gli impianti
     */
    @GetMapping("/nearby")
    @Operation(operationId = "listNearbySkiResorts", summary = "Find ski resorts within a given distance in meters from coordinates")
    public List<SkiResortResponse> findNearby(
            @RequestParam("lon") @DecimalMin("-180") @DecimalMax("180") double lon,
            @RequestParam("lat") @DecimalMin("-90") @DecimalMax("90") double lat,
            @RequestParam(defaultValue = "50000.0") @Min(1) @Max(50000) double radius,
            @RequestParam(defaultValue = "50") @Min(1) @Max(50) int limit
    ) {
        return skiResortService.findNearby(lon, lat, radius, limit).stream().map(skiMapper::toResponse).toList();
    }

    /**
     * @param id impianto
     * @return 200 con l'impianto, 404 se non esiste
     */
    @GetMapping("/{id}")
    @Operation(operationId = "getSkiResort", summary = "Get a ski resort with its indicative status for today")
    public SkiResortResponse get(@PathVariable UUID id) {
        return skiMapper.toResponse(skiResortService.get(id));
    }

    /**
     * Giorni aperti e skipass disponibili, estremi compresi.
     *
     * @param id     impianto
     * @param from   primo giorno, da oggi
     * @param to     ultimo giorno compreso, al massimo 31 giorni in tutto
     * @param skiers sciatori su cui calcolare il totale
     * @return 200 con la disponibilità; 422 se l'intervallo non è valido
     */
    @GetMapping("/{id}/availability")
    @Operation(operationId = "getSkiPassAvailability", summary = "Open days and available ski passes in a date range [from, to] of at most 31 days")
    public SkiPassAvailabilityResponse availability(
            @PathVariable UUID id,
            @RequestParam("from") @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam("to") @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(defaultValue = "1") @Min(1) @Max(10) int skiers
    ) {
        return skiMapper.toResponse(skiResortService.availability(id, from, to, skiers));
    }

    /**
     * Sostituisce stagione, prezzo e capienza.
     *
     * @param id      impianto
     * @param ifMatch versione letta dal client
     * @param request nuovi valori
     * @return 200 con l'impianto aggiornato; 403 se l'utente non lo gestisce; 409 se è cambiato nel frattempo o la
     *         capienza è sotto gli skipass venduti
     */
    @PutMapping("/{id}/settings")
    @Operation(operationId = "updateSkiResortSettings", summary = "Replace season, price and daily capacity of a ski resort",
            security = @SecurityRequirement(name = "bearerAuth"))
    public SkiResortResponse updateSettings(
            @PathVariable UUID id,
            @RequestHeader(HttpHeaders.IF_MATCH) String ifMatch,
            @Valid @RequestBody UpdateSkiResortSettingsRequest request
    ) {
        return skiMapper.toResponse(skiResortService.updateSettings(currentUser.getRequiredUserId(), currentUser.isAdmin(), id,
                IfMatch.parseVersion(ifMatch), skiMapper.toCommand(request)));
    }

    /**
     * Apre o chiude l'impianto fino a un giorno, o toglie la decisione.
     *
     * @param id      impianto
     * @param ifMatch versione letta dal client
     * @param request stato e ultimo giorno, entrambi {@code null} per togliere la decisione
     * @return 200 con l'impianto aggiornato; 403 se l'utente non lo gestisce; 409 se è cambiato nel frattempo
     */
    @PutMapping("/{id}/override")
    @Operation(operationId = "setSkiResortOverride", summary = "Open or close a ski resort until a date, or clear the manual status",
            security = @SecurityRequirement(name = "bearerAuth"))
    public SkiResortResponse setOverride(
            @PathVariable UUID id,
            @RequestHeader(HttpHeaders.IF_MATCH) String ifMatch,
            @Valid @RequestBody SkiResortOverrideRequest request
    ) {
        return skiMapper.toResponse(skiResortService.setOverride(currentUser.getRequiredUserId(), currentUser.isAdmin(), id,
                IfMatch.parseVersion(ifMatch), request.status(), request.until()));
    }
}
