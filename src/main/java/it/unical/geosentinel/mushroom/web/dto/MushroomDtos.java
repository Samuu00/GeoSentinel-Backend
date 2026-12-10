// DTO dell'API REST dei funghi: specie del catalogo, richieste e risposte dei posti segnalati, modello di
// riconoscimento (M14.4).
package it.unical.geosentinel.mushroom.web.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import it.unical.geosentinel.mushroom.application.MushroomModelService;
import it.unical.geosentinel.mushroom.domain.Edibility;
import it.unical.geosentinel.mushroom.domain.MushroomDanger;
import it.unical.geosentinel.mushroom.domain.MushroomSpot;
import it.unical.geosentinel.mushroom.domain.SpotVisibility;
import it.unical.geosentinel.shared.web.geo.GeoPointDto;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

/**
 * Contenitore dei record di richiesta e risposta dei funghi.
 */
public final class MushroomDtos {
    private MushroomDtos() {}

    /** Testo senza il carattere NUL, che PostgreSQL rifiuta nelle colonne di testo (sarebbe un 500). */
    private static final String NO_NUL = "[^\\x00]*";

    /**
     * Specie del catalogo. {@code edibility} e {@code lookalikeCodes} l'app li mostra solo insieme all'avviso di far
     * controllare ogni fungo da un esperto.
     *
     * @param seasonFromMonth primo mese della stagione (1-12)
     * @param seasonToMonth   ultimo mese, compreso; minore del primo se la stagione è a cavallo d'anno
     * @param source          fonte dei dati
     */
    public record SpeciesResponse(
            @Schema(requiredMode = REQUIRED) String code,
            @Schema(requiredMode = REQUIRED) String scientificName,
            @Schema(requiredMode = REQUIRED) String commonNameIt,
            @Schema(requiredMode = REQUIRED) Edibility edibility,
            @Schema(requiredMode = REQUIRED) int seasonFromMonth,
            @Schema(requiredMode = REQUIRED) int seasonToMonth,
            Integer altitudeMinM,
            Integer altitudeMaxM,
            String habitat,
            @Schema(requiredMode = REQUIRED) List<String> lookalikeCodes,
            @Schema(requiredMode = REQUIRED) String source
    ) {}

    /**
     * Corpo della creazione di un posto.
     *
     * @param speciesCode specie del catalogo, facoltativa
     * @param foundOn     giorno del ritrovamento, non nel futuro (giorno di Roma)
     * @param note        nota facoltativa
     * @param visibility  {@code PRIVATE} (solo tu) o {@code PUBLIC} (tutti gli utenti autenticati)
     */
    public record CreateSpotRequest(
            @NotNull(message = "Location is required") @Valid GeoPointDto location,
            @Size(max = 60, message = "Species code must not exceed 60 characters")
            @Pattern(regexp = NO_NUL, message = "Species code must not contain NUL characters") String speciesCode,
            @NotNull(message = "Finding date is required") LocalDate foundOn,
            @Size(max = MushroomSpot.NOTE_MAX_LENGTH, message = "Note must not exceed 500 characters")
            @Pattern(regexp = NO_NUL, message = "Note must not contain NUL characters") String note,
            @NotNull(message = "Visibility is required") SpotVisibility visibility
    ) {}

    /**
     * Corpo del cambio di visibilità.
     *
     * @param visibility nuova visibilità
     */
    public record ChangeSpotVisibilityRequest(
            @NotNull(message = "Visibility is required") SpotVisibility visibility
    ) {}

    /**
     * Posto restituito al client. Non contiene l'autore: {@code mine} dice se è tuo.
     *
     * @param hidden {@code true} se un gestore del parco l'ha nascosto: lo vede solo chi l'ha segnalato
     */
    public record SpotResponse(
            @Schema(requiredMode = REQUIRED) UUID id,
            @Schema(requiredMode = REQUIRED) GeoPointDto location,
            String speciesCode,
            @Schema(requiredMode = REQUIRED) LocalDate foundOn,
            String note,
            @Schema(requiredMode = REQUIRED) SpotVisibility visibility,
            @Schema(requiredMode = REQUIRED) boolean mine,
            @Schema(requiredMode = REQUIRED) boolean hidden,
            @Schema(requiredMode = REQUIRED) Instant createdAt,
            // Prima foto del posto, null se non ne ha; l'URL firmato vale pochi minuti, poi si chiede per id
            UUID coverMediaId,
            String coverUrl
    ) {}

    /** Post di un posto: una foto con il nome di chi l'ha pubblicata. */
    public record SpotPostResponse(
            @Schema(requiredMode = REQUIRED) UUID id,
            // URL firmato, valido pochi minuti: scaduto, se ne chiede uno con GET /media/{id}/download-url
            @Schema(requiredMode = REQUIRED) String imageUrl,
            @Schema(requiredMode = REQUIRED) String authorName,
            // Foto profilo dell'autore, null se non ne ha una: l'id per la cache dell'app, l'URL firmato vale pochi minuti
            UUID authorAvatarMediaId,
            String authorAvatarUrl,
            @Schema(requiredMode = REQUIRED) boolean mine,
            @Schema(requiredMode = REQUIRED) boolean canDelete,
            @Schema(requiredMode = REQUIRED) Instant createdAt
    ) {}

    /**
     * Corpo della registrazione di un modello già caricato su MinIO.
     *
     * @param version versione, uguale a quella di labels.json (ad esempio {@code 2026-12-08.1})
     */
    public record RegisterModelRequest(
            @NotNull(message = "Version is required")
            @Pattern(regexp = MushroomModelService.VERSION_REGEX, message = "Version must be 1-40 letters, digits, '.', '-' or '_'")
            String version
    ) {}

    /**
     * Versione registrata del modello.
     *
     * @param classCount numero delle classi
     */
    public record ModelSummaryResponse(
            @Schema(requiredMode = REQUIRED) String version,
            @Schema(requiredMode = REQUIRED) String sha256,
            @Schema(requiredMode = REQUIRED) long sizeBytes,
            @Schema(requiredMode = REQUIRED) int classCount,
            @Schema(requiredMode = REQUIRED) float threshold,
            @Schema(requiredMode = REQUIRED) boolean active,
            @Schema(requiredMode = REQUIRED) Instant createdAt
    ) {}

    /**
     * Preparazione della foto: lato corto a {@code resize}, ritaglio centrale {@code width × height}, poi
     * {@code (valore / 255 - mean) / std} per canale RGB.
     */
    public record ModelInputResponse(
            @Schema(requiredMode = REQUIRED) int width,
            @Schema(requiredMode = REQUIRED) int height,
            @Schema(requiredMode = REQUIRED) int resize,
            @Schema(requiredMode = REQUIRED) List<Float> mean,
            @Schema(requiredMode = REQUIRED) List<Float> std
    ) {}

    /**
     * Scheda di una classe del modello. Non c'è la commestibilità, mai: il riconoscimento non è un via libera.
     *
     * @param commonNameIt nome comune, assente se la fonte non lo dà
     * @param danger       {@code TOXIC} o {@code DEADLY}; assente vuol dire "non valutata" se {@code inCatalogue} è
     *                     {@code false}, "nessun pericolo indicato dalla fonte" se è {@code true}
     * @param inCatalogue  {@code true} se la specie ha la scheda completa in {@code /mushrooms/species}
     */
    public record ModelClassResponse(
            @Schema(requiredMode = REQUIRED) String code,
            @Schema(requiredMode = REQUIRED) String scientificName,
            String commonNameIt,
            @Schema(description = "TOXIC or DEADLY according to the cited source (TOXIC also when toxic only if undercooked: "
                    + "the condition is in source). Absent means NOT ASSESSED when inCatalogue is false, and no danger "
                    + "reported by the source when inCatalogue is true. Never a sign of edibility.")
            MushroomDanger danger,
            @Schema(requiredMode = REQUIRED) List<String> lookalikeCodes,
            @Schema(requiredMode = REQUIRED, description = "True if the species has the full card in /mushrooms/species; "
                    + "false for a reduced card, whose danger may be not assessed")
            boolean inCatalogue,
            @Schema(requiredMode = REQUIRED) String source
    ) {}

    /**
     * Modello attivo. L'app lo scarica quando cambia {@code version} e lo usa solo se lo SHA-256 del file torna.
     *
     * @param modelUrl  URL firmato del file ONNX, valido 15 minuti
     * @param threshold probabilità minima della prima classe sotto cui la risposta è "non riconosciuto"
     * @param classes   schede delle classi, nell'ordine dell'uscita del modello
     */
    public record CurrentModelResponse(
            @Schema(requiredMode = REQUIRED) String version,
            @Schema(requiredMode = REQUIRED) String modelUrl,
            @Schema(requiredMode = REQUIRED) String sha256,
            @Schema(requiredMode = REQUIRED) long sizeBytes,
            @Schema(requiredMode = REQUIRED) ModelInputResponse input,
            @Schema(requiredMode = REQUIRED) float threshold,
            @Schema(requiredMode = REQUIRED) List<ModelClassResponse> classes
    ) {}
}
