// Controller REST dei posti dei funghi, sotto /api/v1/mushroom-spots. Tutte le rotte richiedono il token e le risposte
// sono no-store: un posto è la posizione di una persona in un giorno.
package it.unical.geosentinel.mushroom.web;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import it.unical.geosentinel.identity.application.UserQueryService;
import it.unical.geosentinel.identity.infrastructure.security.CurrentUser;
import it.unical.geosentinel.media.application.MediaService;
import it.unical.geosentinel.media.application.dto.MediaCommands.PhotoLink;
import it.unical.geosentinel.media.application.dto.MediaCommands.PostView;
import it.unical.geosentinel.media.domain.MediaTargetType;
import it.unical.geosentinel.mushroom.application.MushroomSpotService;
import it.unical.geosentinel.mushroom.application.dto.MushroomViews.SpotView;
import it.unical.geosentinel.mushroom.web.dto.MushroomDtos.ChangeSpotVisibilityRequest;
import it.unical.geosentinel.mushroom.web.dto.MushroomDtos.CreateSpotRequest;
import it.unical.geosentinel.mushroom.web.dto.MushroomDtos.SpotPostResponse;
import it.unical.geosentinel.mushroom.web.dto.MushroomDtos.SpotResponse;
import it.unical.geosentinel.mushroom.web.dto.MushroomMapper;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.PageableDefault;
import org.springframework.data.web.PagedModel;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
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
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Espone i posti. L'utente corrente si ricava dal JWT tramite {@link CurrentUser}.
 */
@RestController
@RequestMapping("/api/v1/mushroom-spots")
@Tag(name = "Mushroom spots", description = "Places where users found mushrooms, private or public")
public class MushroomSpotController {
    /** Campi ammessi nel sort di "I miei posti": un campo sconosciuto darebbe 500 alla query. */
    private static final Set<String> SORTABLE_FIELDS = Set.of("createdAt", "foundOn");
    private static final Set<String> POST_SORTABLE_FIELDS = Set.of("createdAt");

    private final MushroomSpotService spotService;
    private final MushroomMapper mapper;
    private final CurrentUser currentUser;
    private final MediaService mediaService;
    private final UserQueryService userQueryService;

    public MushroomSpotController(MushroomSpotService spotService, MushroomMapper mapper, CurrentUser currentUser,
                                  MediaService mediaService, UserQueryService userQueryService) {
        this.spotService = spotService;
        this.mapper = mapper;
        this.currentUser = currentUser;
        this.mediaService = mediaService;
        this.userQueryService = userQueryService;
    }

    /**
     * Risposta con la copertina: i posti passati sono già quelli che l'utente può vedere. Un posto non condiviso lo vede
     * solo il proprietario, cioè chi chiede: la sua copertina viene solo dalle sue foto.
     */
    private List<SpotResponse> toResponses(List<SpotView> views) {
        UUID me = currentUser.getRequiredUserId();
        List<UUID> ids = views.stream().map(SpotView::id).toList();
        Set<UUID> diaries = views.stream().filter(v -> !v.shared()).map(SpotView::id).collect(Collectors.toSet());
        Map<UUID, PhotoLink> covers = mediaService.coversOf(MediaTargetType.MUSHROOM_SPOT, ids, diaries, me);
        // Visibilità ricontrollata dopo aver letto le chiavi delle copertine: un posto reso privato nel frattempo perde la
        // copertina. Se lo diventa dopo questo controllo, l'URL punta alla chiave vecchia, che il cambio di chiavi revoca.
        Set<UUID> stillVisible = covers.isEmpty() ? Set.of() : spotService.visibleIdsOf(me, covers.keySet());
        return views.stream().map(v -> {
            PhotoLink cover = stillVisible.contains(v.id()) ? covers.get(v.id()) : null;
            return mapper.toResponse(v, cover == null ? null : cover.mediaId(), cover == null ? null : cover.url());
        }).toList();
    }

    private SpotResponse toResponse(SpotView view) {
        return toResponses(List.of(view)).getFirst();
    }

    /**
     * @param request dati del posto
     * @return 201 con il posto; 422 se la data è nel futuro o la specie non esiste; 429 oltre 30 posti al giorno
     */
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED) // solo per la documentazione OpenAPI: a runtime lo status lo decide la ResponseEntity
    @Operation(operationId = "createMushroomSpot", summary = "Mark a place where you found mushrooms (at most 30 a day)",
            security = @SecurityRequirement(name = "bearerAuth"))
    public ResponseEntity<SpotResponse> create(@Valid @RequestBody CreateSpotRequest request) {
        SpotView created = spotService.create(currentUser.getRequiredUserId(), mapper.toCommand(request));
        URI location = ServletUriComponentsBuilder.fromCurrentRequest().path("/{id}").buildAndExpand(created.id()).toUri();
        return ResponseEntity.created(location).body(mapper.toResponse(created, null, null));
    }

    /**
     * @return i propri posti in ogni stato più quelli pubblici e non nascosti degli altri, dal più vicino
     */
    @GetMapping("/nearby")
    @Operation(operationId = "listNearbyMushroomSpots", summary = "List mushroom spots visible to you near coordinates, nearest first",
            security = @SecurityRequirement(name = "bearerAuth"))
    public List<SpotResponse> nearby(
            @RequestParam @DecimalMin("-180.0") @DecimalMax("180.0") double lon,
            @RequestParam @DecimalMin("-90.0") @DecimalMax("90.0") double lat,
            @RequestParam(defaultValue = "5000.0") @Min(1) @Max(50000) double radius,
            @RequestParam(defaultValue = "30") @Min(1) @Max(50) int limit
    ) {
        return toResponses(spotService.findNearby(currentUser.getRequiredUserId(), lon, lat, radius, limit));
    }

    /**
     * @param pageable paginazione; si può ordinare per createdAt o foundOn
     * @return i propri posti, anche quelli nascosti dal gestore
     */
    @GetMapping("/mine")
    @Operation(operationId = "listMyMushroomSpots", summary = "List your mushroom spots, newest first",
            security = @SecurityRequirement(name = "bearerAuth"))
    public PagedModel<SpotResponse> mine(
            @ParameterObject @PageableDefault(size = 20, sort = "createdAt", direction = Sort.Direction.DESC) Pageable pageable
    ) {
        checkSort(pageable, SORTABLE_FIELDS);
        Page<SpotView> page = spotService.mine(currentUser.getRequiredUserId(), pageable);
        return new PagedModel<>(new PageImpl<>(toResponses(page.getContent()), page.getPageable(), page.getTotalElements()));
    }

    /** Un campo di sort sconosciuto darebbe 500 alla query: 400 prima. */
    private static void checkSort(Pageable pageable, Set<String> allowed) {
        for (Sort.Order order : pageable.getSort()) {
            if (!allowed.contains(order.getProperty())) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "Cannot sort by '" + order.getProperty() + "'. Allowed: " + allowed);
            }
        }
    }

    /**
     * Post del posto, dal più recente: il diario del proprietario (solo i suoi post) se è privato o nascosto, il feed di
     * chi lo vede se è pubblico.
     *
     * @param id       posto
     * @param pageable paginazione; si ordina solo per createdAt
     * @return i post; 404 se il posto non esiste o non lo puoi vedere
     */
    @GetMapping("/{id}/posts")
    @Operation(operationId = "listMushroomSpotPosts", summary = "List the photos posted on a mushroom spot you can see, newest first",
            security = @SecurityRequirement(name = "bearerAuth"))
    public PagedModel<SpotPostResponse> posts(
            @PathVariable UUID id,
            @ParameterObject @PageableDefault(size = 20, sort = "createdAt", direction = Sort.Direction.DESC) Pageable pageable
    ) {
        checkSort(pageable, POST_SORTABLE_FIELDS);
        UUID me = currentUser.getRequiredUserId();
        SpotView spot = spotService.get(me, id);
        // Posto non condiviso (privato o nascosto): lo vede solo il proprietario, ed è il suo diario con i soli suoi post.
        // Quelli degli altri restano salvati e tornano nel feed se il posto torna pubblico.
        Page<PostView> page = mediaService.postsOf(MediaTargetType.MUSHROOM_SPOT, id, spot.shared() ? null : me, pageable);
        // Le chiavi delle foto sono lette in un'altra transazione: se intanto il posto è diventato privato, chi non ne è il
        // proprietario non deve ricevere gli URL delle chiavi nuove. Si ricontrolla dopo la lettura (404 se non lo vede più);
        // se diventa privato dopo questo controllo, gli URL puntano alle chiavi vecchie, che il cambio di chiavi revoca.
        SpotView now = spotService.get(me, id);
        if (now.shared() != spot.shared()) {
            // Solo il proprietario arriva qui (gli altri non vedono un posto non condiviso): si rilegge con il filtro giusto.
            page = mediaService.postsOf(MediaTargetType.MUSHROOM_SPOT, id, now.shared() ? null : me, pageable);
        }
        boolean moderator = now.mine() || currentUser.isAdmin();
        Set<UUID> authors = page.getContent().stream().map(PostView::ownerId).collect(Collectors.toSet());
        Map<UUID, String> names = userQueryService.displayNamesOf(authors);
        // Chi vede il post vede anche la foto profilo del suo autore, come già il nome.
        Map<UUID, PhotoLink> avatars = mediaService.avatarsOf(authors);
        return new PagedModel<>(page.map(p -> {
            PhotoLink avatar = avatars.get(p.ownerId());
            return new SpotPostResponse(p.mediaId(), p.url(), names.getOrDefault(p.ownerId(), "Unknown user"),
                    avatar == null ? null : avatar.mediaId(), avatar == null ? null : avatar.url(),
                    p.ownerId().equals(me), p.ownerId().equals(me) || moderator, p.createdAt());
        }));
    }

    /**
     * @param id posto
     * @return 200 con il posto; 404 se non esiste o non lo puoi vedere
     */
    @GetMapping("/{id}")
    @Operation(operationId = "getMushroomSpot", summary = "Get a mushroom spot visible to you",
            security = @SecurityRequirement(name = "bearerAuth"))
    public SpotResponse get(@PathVariable UUID id) {
        return toResponse(spotService.get(currentUser.getRequiredUserId(), id));
    }

    /**
     * @param id      posto
     * @param request nuova visibilità
     * @return 200 con il posto; 404 se non è tuo
     */
    @PatchMapping("/{id}/visibility")
    @Operation(operationId = "changeMushroomSpotVisibility", summary = "Make your mushroom spot private or public (a spot hidden by the park stays hidden)",
            security = @SecurityRequirement(name = "bearerAuth"))
    public SpotResponse changeVisibility(@PathVariable UUID id, @Valid @RequestBody ChangeSpotVisibilityRequest request) {
        return toResponse(spotService.changeVisibility(currentUser.getRequiredUserId(), id, request.visibility()));
    }

    /**
     * @param id posto pubblico
     * @return 200 con il posto nascosto; 404 se non esiste o è privato
     */
    @PostMapping("/{id}/hide")
    @Operation(operationId = "hideMushroomSpot", summary = "Hide a public mushroom spot from other users (park manager)",
            security = @SecurityRequirement(name = "bearerAuth"))
    public SpotResponse hide(@PathVariable UUID id) {
        return toResponse(spotService.hide(currentUser.getRequiredUserId(), id));
    }

    /**
     * @param id posto
     * @return 204; 404 se non è tuo (un ADMIN cancella qualsiasi posto)
     */
    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(operationId = "deleteMushroomSpot", summary = "Delete your mushroom spot (an admin can delete any)",
            security = @SecurityRequirement(name = "bearerAuth"))
    public ResponseEntity<Void> delete(@PathVariable UUID id) {
        spotService.delete(currentUser.getRequiredUserId(), currentUser.isAdmin(), id);
        return ResponseEntity.noContent().build();
    }
}
