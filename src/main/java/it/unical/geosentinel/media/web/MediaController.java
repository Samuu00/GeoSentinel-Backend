// Controller REST dei file, sotto /api/v1/media. Il caricamento avviene in due passi: il client chiede
// un'autorizzazione, invia il file direttamente allo storage e poi conferma. Le altre rotte restituiscono
// metadati, URL firmati per il download e permettono di cancellare un file. Tutte richiedono il token.
package it.unical.geosentinel.media.web;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import it.unical.geosentinel.identity.infrastructure.security.CurrentUser;
import it.unical.geosentinel.media.application.MediaService;
import it.unical.geosentinel.media.application.dto.MediaCommands.MediaFileView;
import it.unical.geosentinel.media.application.dto.MediaCommands.UploadSessionView;
import it.unical.geosentinel.media.domain.MediaTargetType;
import it.unical.geosentinel.media.web.dto.MediaDtos.DownloadUrlResponse;
import it.unical.geosentinel.media.web.dto.MediaDtos.InitUploadRequest;
import it.unical.geosentinel.media.web.dto.MediaDtos.MediaResponse;
import it.unical.geosentinel.media.web.dto.MediaDtos.UploadSessionResponse;
import it.unical.geosentinel.media.web.dto.MediaMapper;
import jakarta.validation.Valid;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.data.web.PageableDefault;
import org.springframework.data.web.PagedModel;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

import java.net.URI;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Espone le operazioni sui media e converte richieste e risposte con {@link MediaMapper}.
 */
@RestController
@RequestMapping("/api/v1/media")
@Tag(name = "Media", description = "Endpoints for managing media uploads via MinIO/S3 presigned URLs")
public class MediaController {
    /** Campi ammessi nel parametro sort: un campo sconosciuto finirebbe nell'ORDER BY e provocherebbe un 500. */
    private static final Set<String> SORTABLE_FIELDS = Set.of("createdAt", "sizeBytes");

    private final MediaService mediaService;
    private final MediaMapper mediaMapper;
    private final CurrentUser currentUser;

    /**
     * @param mediaService service dei media
     * @param mediaMapper  mapper tra DTO REST e oggetti del service
     * @param currentUser  accesso all'utente autenticato
     */
    public MediaController(MediaService mediaService, MediaMapper mediaMapper, CurrentUser currentUser) {
        this.mediaService = mediaService;
        this.mediaMapper = mediaMapper;
        this.currentUser = currentUser;
    }

    /**
     * Primo passo del caricamento: restituisce la policy firmata (URL e campi del form) per inviare il
     * file direttamente allo storage.
     *
     * @param request nome, tipo, dimensione ed eventuale entità a cui allegare il file
     * @return 201 con la sessione di caricamento; Location punta ai metadati del file
     */
    @PostMapping("/upload-requests")
    @ResponseStatus(HttpStatus.CREATED) // solo per la documentazione OpenAPI: a runtime lo status lo decide la ResponseEntity
    @Operation(operationId = "createUploadRequest", summary = "Request an upload: returns a presigned POST policy (URL + form fields) for direct upload to storage", security = @SecurityRequirement(name = "bearerAuth"))
    public ResponseEntity<UploadSessionResponse> initiateUpload(@Valid @RequestBody InitUploadRequest request) {
        UUID ownerId = currentUser.getRequiredUserId();
        UploadSessionView session = mediaService.initiateUpload(ownerId, mediaMapper.toCommand(request));
        URI location = ServletUriComponentsBuilder.fromCurrentContextPath()
                .path("/api/v1/media/{id}")
                .buildAndExpand(session.mediaId())
                .toUri();
        return ResponseEntity.created(location).body(mediaMapper.toResponse(session));
    }

    /**
     * Secondo passo: conferma che il file è stato inviato. Il server ne verifica dimensione e formato.
     *
     * @param id identificativo del file
     * @return 200 con i metadati, nello stato READY oppure QUARANTINED
     */
    @PostMapping("/{id}/confirm")
    @Operation(operationId = "confirmUpload", summary = "Confirm upload completion after pushing to storage (size and content are verified)", security = @SecurityRequirement(name = "bearerAuth"))
    public ResponseEntity<MediaResponse> confirmUpload(@PathVariable UUID id) {
        UUID ownerId = currentUser.getRequiredUserId();
        MediaFileView file = mediaService.confirmUpload(ownerId, id);
        return ResponseEntity.ok(mediaMapper.toResponse(file));
    }

    /**
     * @param id identificativo del file
     * @return 200 con i metadati, 404 se il file non è visibile
     */
    @GetMapping("/{id}")
    @Operation(operationId = "getMedia", summary = "Get media file details by ID", security = @SecurityRequirement(name = "bearerAuth"))
    public ResponseEntity<MediaResponse> getMedia(@PathVariable UUID id) {
        MediaFileView media = mediaService.getMedia(currentUser.getRequiredUserId(), id);
        return ResponseEntity.ok(mediaMapper.toResponse(media));
    }

    /**
     * @param id identificativo del file
     * @return 200 con un URL firmato e temporaneo per il download
     */
    @GetMapping("/{id}/download-url")
    @Operation(operationId = "getMediaDownloadUrl", summary = "Get a temporary presigned GET URL for downloading media", security = @SecurityRequirement(name = "bearerAuth"))
    public ResponseEntity<DownloadUrlResponse> getDownloadUrl(@PathVariable UUID id) {
        String url = mediaService.getPresignedDownloadUrl(currentUser.getRequiredUserId(), id);
        return ResponseEntity.ok(new DownloadUrlResponse(id, url));
    }

    /**
     * Elenca i file pronti allegati a un'entità.
     *
     * @param entityType tipo dell'entità
     * @param entityId   id dell'entità
     * @return 200 con i metadati, 404 se l'entità non è visibile
     */
    @GetMapping("/attached")
    @Operation(operationId = "findAttachedMedia", summary = "Get media attachments linked to a specific entity (TRAIL, HAZARD_REPORT, REFUGE or MUSHROOM_SPOT)", security = @SecurityRequirement(name = "bearerAuth"))
    public ResponseEntity<List<MediaResponse>> getAttachedMedia(
            @RequestParam MediaTargetType entityType,
            @RequestParam UUID entityId
    ) {
        List<MediaFileView> media = mediaService.getAttachedMedia(entityType, entityId);
        return ResponseEntity.ok(media.stream().map(mediaMapper::toResponse).toList());
    }

    /**
     * Elenca i file dell'utente corrente, di default dal più recente.
     *
     * @param pageable paginazione; si può ordinare per createdAt o sizeBytes
     * @return la pagina dei file
     */
    @GetMapping("/my")
    @Operation(operationId = "findMyMedia", summary = "List current user's uploaded media", security = @SecurityRequirement(name = "bearerAuth"))
    public PagedModel<MediaResponse> getMyMedia(
            @ParameterObject @PageableDefault(size = 20, sort = "createdAt", direction = Sort.Direction.DESC) Pageable pageable
    ) {
        checkSortable(pageable.getSort());
        UUID ownerId = currentUser.getRequiredUserId();
        return new PagedModel<>(mediaService.getUserMedia(ownerId, pageable).map(mediaMapper::toResponse));
    }

    /**
     * Cancella un file e il relativo oggetto nello storage; è permesso al proprietario o a un amministratore.
     *
     * @param id identificativo del file
     * @return 204
     */
    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT) // solo per la documentazione OpenAPI: a runtime lo status lo decide la ResponseEntity
    @Operation(operationId = "deleteMedia", summary = "Delete an uploaded media file and purge it from object storage (owner or admin)", security = @SecurityRequirement(name = "bearerAuth"))
    public ResponseEntity<Void> deleteMedia(@PathVariable UUID id) {
        mediaService.deleteMedia(currentUser.getRequiredUserId(), currentUser.isAdmin(), id);
        return ResponseEntity.noContent().build();
    }

    /**
     * @param sort ordinamento richiesto dal client
     * @throws ResponseStatusException 400 se compare un campo non ammesso
     */
    static void checkSortable(Sort sort) {
        for (Sort.Order order : sort) {
            if (!SORTABLE_FIELDS.contains(order.getProperty())) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "Cannot sort by '" + order.getProperty() + "'. Allowed: " + SORTABLE_FIELDS);
            }
        }
    }
}
