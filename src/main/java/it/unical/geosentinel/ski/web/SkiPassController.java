// Controller REST degli skipass, sotto /api/v1/ski-passes e non sotto /ski-resorts, dove le GET sono pubbliche. Tutte le
// rotte richiedono il token e lavorano solo sugli skipass dell'utente autenticato.
package it.unical.geosentinel.ski.web;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import it.unical.geosentinel.identity.infrastructure.security.CurrentUser;
import it.unical.geosentinel.ski.application.SkiPassCheckoutService;
import it.unical.geosentinel.ski.application.SkiPassService;
import it.unical.geosentinel.ski.application.dto.SkiViews.SkiPassResult;
import it.unical.geosentinel.ski.web.dto.SkiDtos.BookSkiPassRequest;
import it.unical.geosentinel.ski.web.dto.SkiDtos.SkiPassResponse;
import it.unical.geosentinel.ski.web.dto.SkiDtos.StartSkiPassCheckoutRequest;
import it.unical.geosentinel.ski.web.dto.SkiMapper;
import jakarta.validation.Valid;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.PageableDefault;
import org.springframework.data.web.PagedModel;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

import java.util.Set;
import java.util.UUID;

/**
 * Espone prenotazione, lettura, pagamento e annullamento degli skipass.
 */
@RestController
@RequestMapping("/api/v1/ski-passes")
@Tag(name = "Ski passes", description = "Daily ski passes of the current user")
public class SkiPassController {
    /** Campi ammessi nel parametro sort. */
    private static final Set<String> SORTABLE_FIELDS = Set.of("firstDay", "lastDay", "createdAt");

    private final SkiPassService skiPassService;
    private final SkiPassCheckoutService checkoutService;
    private final CurrentUser currentUser;
    private final SkiMapper skiMapper;

    public SkiPassController(SkiPassService skiPassService, SkiPassCheckoutService checkoutService, CurrentUser currentUser,
                             SkiMapper skiMapper) {
        this.skiPassService = skiPassService;
        this.checkoutService = checkoutService;
        this.currentUser = currentUser;
        this.skiMapper = skiMapper;
    }

    /**
     * Prenota uno skipass; un ritentativo con la stessa Idempotency-Key riceve 200 con quello già creato.
     *
     * @param request        impianto, giorni e sciatori
     * @param idempotencyKey chiave generata dal client
     * @return 201 con lo skipass creato, oppure 200 per un ritentativo
     */
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED) // solo per la documentazione OpenAPI: a runtime lo status lo decide la ResponseEntity
    @Operation(
            operationId = "bookSkiPass",
            summary = "Book a ski pass for 1 to 7 consecutive days",
            security = @SecurityRequirement(name = "bearerAuth"),
            parameters = {
                    @Parameter(
                            name = "Idempotency-Key",
                            in = ParameterIn.HEADER,
                            required = true,
                            description = "Unique client-generated key (UUID) to prevent duplicated booking execution",
                            schema = @Schema(type = "string", format = "uuid")
                    )
            }
    )
    public ResponseEntity<SkiPassResponse> book(
            @Valid @RequestBody BookSkiPassRequest request,
            @RequestHeader("Idempotency-Key") UUID idempotencyKey
    ) {
        SkiPassResult result = skiPassService.book(currentUser.getRequiredUserId(), idempotencyKey, skiMapper.toCommand(request));
        SkiPassResponse body = skiMapper.toResponse(result.pass());
        if (!result.created()) {
            return ResponseEntity.ok(body);
        }
        return ResponseEntity.created(ServletUriComponentsBuilder.fromCurrentRequest().path("/{id}").buildAndExpand(body.id()).toUri())
                .body(body);
    }

    /**
     * @param pageable paginazione; si può ordinare per firstDay, lastDay o createdAt
     * @return gli skipass dell'utente, di default dal primo giorno più lontano
     */
    @GetMapping("/my")
    @Operation(operationId = "listMySkiPasses", summary = "List current user's ski passes", security = @SecurityRequirement(name = "bearerAuth"))
    public PagedModel<SkiPassResponse> listMine(
            @ParameterObject @PageableDefault(size = 20, sort = "firstDay", direction = Sort.Direction.DESC) Pageable pageable
    ) {
        // Un campo sconosciuto darebbe un errore di Spring Data e quindi un 500.
        for (Sort.Order order : pageable.getSort()) {
            if (!SORTABLE_FIELDS.contains(order.getProperty())) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "Cannot sort by '" + order.getProperty() + "'. Allowed: " + SORTABLE_FIELDS);
            }
        }
        return new PagedModel<>(skiPassService.list(currentUser.getRequiredUserId(), pageable).map(skiMapper::toResponse));
    }

    /**
     * @param id skipass
     * @return 200 con lo skipass, 404 se non esiste o è di un altro utente
     */
    @GetMapping("/{id}")
    @Operation(operationId = "getSkiPass", summary = "Get one of the current user's ski passes", security = @SecurityRequirement(name = "bearerAuth"))
    public SkiPassResponse get(@PathVariable UUID id) {
        return skiMapper.toResponse(skiPassService.get(currentUser.getRequiredUserId(), id));
    }

    /**
     * Apre la pagina di pagamento con il metodo scelto, come per le prenotazioni dei rifugi.
     *
     * @param id      skipass
     * @param request metodo scelto
     * @return 200 con lo skipass; 404 se non esiste o è di un altro utente; 409 se il tempo è finito; 503 se il provider
     *         non risponde
     */
    @PostMapping("/{id}/payment/checkout")
    @Operation(operationId = "startSkiPassCheckout", summary = "Open the payment page of a ski pass with the chosen method", security = @SecurityRequirement(name = "bearerAuth"))
    public SkiPassResponse startCheckout(@PathVariable UUID id, @Valid @RequestBody StartSkiPassCheckoutRequest request) {
        return skiMapper.toResponse(checkoutService.startCheckout(currentUser.getRequiredUserId(), id, request.method()));
    }

    /**
     * Allinea con il provider uno skipass in attesa di pagamento, al ritorno dalla pagina di pagamento.
     *
     * @param id skipass
     * @return 200 con lo skipass; 404 se non esiste o è di un altro utente; 503 se il provider non risponde
     */
    @PostMapping("/{id}/payment/sync")
    @Operation(operationId = "syncSkiPassPayment", summary = "Refresh the payment status of a ski pass", security = @SecurityRequirement(name = "bearerAuth"))
    public SkiPassResponse syncPayment(@PathVariable UUID id) {
        return skiMapper.toResponse(checkoutService.syncPayment(currentUser.getRequiredUserId(), id));
    }

    /**
     * @param id skipass
     * @return 204; 404 se non esiste o è di un altro utente; 422 se non si può più annullare; 503 se il provider di
     *         pagamento non risponde (la chiusura resta registrata e si completa da sola)
     */
    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT) // solo per la documentazione OpenAPI: a runtime lo status lo decide la ResponseEntity
    @Operation(operationId = "cancelSkiPass", summary = "Cancel a ski pass, refunding it if it was paid online", security = @SecurityRequirement(name = "bearerAuth"))
    public ResponseEntity<Void> cancel(@PathVariable UUID id) {
        checkoutService.cancel(currentUser.getRequiredUserId(), id);
        return ResponseEntity.noContent().build();
    }
}
