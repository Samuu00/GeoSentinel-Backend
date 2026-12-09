// Controller REST del modello di riconoscimento dei funghi (M14.4), sotto /api/v1/mushroom-models. Registrazione e
// attivazione solo per un ADMIN (il controllo è nel service); il modello attivo per ogni utente autenticato. Tutte le
// risposte sono no-store (default di SecurityConfig): /current contiene un URL firmato.
package it.unical.geosentinel.mushroom.web;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import it.unical.geosentinel.mushroom.application.MushroomModelService;
import it.unical.geosentinel.mushroom.web.dto.MushroomDtos.CurrentModelResponse;
import it.unical.geosentinel.mushroom.web.dto.MushroomDtos.ModelSummaryResponse;
import it.unical.geosentinel.mushroom.web.dto.MushroomDtos.RegisterModelRequest;
import it.unical.geosentinel.mushroom.web.dto.MushroomMapper;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Espone le versioni del modello.
 */
@RestController
@RequestMapping("/api/v1/mushroom-models")
@Tag(name = "Mushroom models", description = "On-device mushroom recognition model")
public class MushroomModelController {
    private final MushroomModelService modelService;
    private final MushroomMapper mapper;

    public MushroomModelController(MushroomModelService modelService, MushroomMapper mapper) {
        this.modelService = modelService;
        this.mapper = mapper;
    }

    /**
     * @param request versione già caricata su MinIO
     * @return la versione registrata, non attiva
     */
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(operationId = "registerMushroomModel",
            summary = "Register a model version already uploaded to storage (ADMIN), not active",
            security = @SecurityRequirement(name = "bearerAuth"))
    public ModelSummaryResponse register(@Valid @RequestBody RegisterModelRequest request) {
        return mapper.toResponse(modelService.register(request.version()));
    }

    /**
     * @param version versione da attivare
     * @return la versione, ora attiva
     */
    @PutMapping("/{version}/active")
    @Operation(operationId = "activateMushroomModel",
            summary = "Make a model version the active one, also to roll back (ADMIN)",
            security = @SecurityRequirement(name = "bearerAuth"))
    public ModelSummaryResponse activate(@PathVariable @Pattern(regexp = MushroomModelService.VERSION_REGEX) String version) {
        return mapper.toResponse(modelService.activate(version));
    }

    /** @return il modello attivo, con l'URL firmato del file e le schede delle classi */
    @GetMapping("/current")
    @Operation(operationId = "getCurrentMushroomModel",
            summary = "Get the active model: signed download URL, SHA-256, input preparation, threshold and classes",
            security = @SecurityRequirement(name = "bearerAuth"))
    public CurrentModelResponse current() {
        return mapper.toResponse(modelService.current());
    }
}
