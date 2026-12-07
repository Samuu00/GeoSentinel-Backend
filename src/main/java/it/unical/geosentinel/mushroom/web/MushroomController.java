// Controller REST del catalogo dei funghi, sotto /api/v1/mushrooms. Le due GET sono pubbliche e hanno l'ETag del
// catalogo (HttpCacheConfig e PUBLIC_CATALOG in SecurityConfig elencano i due path esatti, non /mushrooms/**:
// sotto lo stesso prefisso M14 aggiunge un POST che deve restare autenticato).
package it.unical.geosentinel.mushroom.web;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import it.unical.geosentinel.mushroom.application.MushroomSeasonService;
import it.unical.geosentinel.mushroom.web.dto.MushroomDtos.SpeciesResponse;
import it.unical.geosentinel.mushroom.web.dto.MushroomMapper;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.List;

/**
 * Espone il catalogo delle specie e la stagione.
 */
@RestController
@RequestMapping("/api/v1/mushrooms")
@Tag(name = "Mushrooms", description = "Mushroom species catalogue and season")
public class MushroomController {
    private final MushroomSeasonService seasonService;
    private final MushroomMapper mapper;

    public MushroomController(MushroomSeasonService seasonService, MushroomMapper mapper) {
        this.seasonService = seasonService;
        this.mapper = mapper;
    }

    /** @return tutte le specie, in ordine di nome scientifico */
    @GetMapping("/species")
    @Operation(operationId = "listMushroomSpecies", summary = "List the mushroom species catalogue")
    public List<SpeciesResponse> species() {
        return seasonService.catalog().stream().map(mapper::toResponse).toList();
    }

    /**
     * @param date     giorno (ISO), di default oggi in Europe/Rome
     * @param altitude quota in metri, facoltativa: se c'è, esclude le specie fuori dalla loro fascia
     * @return le specie in stagione
     */
    @GetMapping("/season")
    @Operation(operationId = "listMushroomsInSeason", summary = "List mushroom species in season on a day, optionally at an altitude")
    public List<SpeciesResponse> season(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
            @RequestParam(required = false) @Min(0) @Max(5000) Integer altitude
    ) {
        return seasonService.inSeason(date, altitude).stream().map(mapper::toResponse).toList();
    }
}
