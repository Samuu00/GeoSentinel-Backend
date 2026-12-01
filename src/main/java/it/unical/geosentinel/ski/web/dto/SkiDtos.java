// DTO dell'API REST di impianti sciistici e skipass: richieste con i vincoli di Bean Validation e risposte.
package it.unical.geosentinel.ski.web.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import it.unical.geosentinel.payment.domain.PaymentMethod;
import it.unical.geosentinel.shared.web.geo.GeoJsonPolygon;
import it.unical.geosentinel.shared.web.geo.GeoPointDto;
import it.unical.geosentinel.ski.domain.SkiPassStatus;
import it.unical.geosentinel.ski.domain.SkiResortStatus;
import it.unical.geosentinel.ski.domain.StatusReason;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

/**
 * Contenitore dei record di richiesta e risposta della feature ski.
 */
public class SkiDtos {
    private static final String MONTH_DAY = "(0[1-9]|1[0-2])-(0[1-9]|[12][0-9]|3[01])";

    /**
     * Impianto sciistico. Lo stato è calcolato per oggi ed è indicativo: non esiste un dato in tempo reale sulla neve.
     *
     * @param id               identificativo
     * @param name             nome
     * @param location         posizione
     * @param area             area di impianti e piste, {@code null} se non si conosce
     * @param altitudeMinM     quota minima in metri, può essere {@code null}
     * @param altitudeMaxM     quota massima in metri, può essere {@code null}
     * @param liftsCount       numero di impianti di risalita, può essere {@code null}
     * @param pistesCount      numero di piste, può essere {@code null}
     * @param seasonStart      primo giorno della stagione ({@code MM-DD}), {@code null} se non impostata
     * @param seasonEnd        ultimo giorno della stagione, anche prima dell'inizio (dicembre → marzo)
     * @param status           stato di oggi
     * @param statusReason     motivo dello stato
     * @param overrideUntil    fino a quando vale la decisione del gestore, solo con motivo {@code MANAGER}
     * @param pricePerDayCents prezzo a persona al giorno in centesimi, {@code null} se non impostato
     * @param dailyCapacity    sciatori al giorno, {@code null} se gli skipass non sono in vendita
     * @param onlinePayment    {@code true} se lo skipass si paga online
     * @param managerId        gestore, {@code null} se lo gestisce solo un ADMIN
     * @param version          versione da mandare in {@code If-Match} nelle modifiche
     */
    public record SkiResortResponse(
            @Schema(requiredMode = REQUIRED) UUID id,
            @Schema(requiredMode = REQUIRED) String name,
            @Schema(requiredMode = REQUIRED) GeoPointDto location,
            GeoJsonPolygon area,
            Integer altitudeMinM,
            Integer altitudeMaxM,
            Integer liftsCount,
            Integer pistesCount,
            String seasonStart,
            String seasonEnd,
            @Schema(requiredMode = REQUIRED) SkiResortStatus status,
            @Schema(requiredMode = REQUIRED) StatusReason statusReason,
            LocalDate overrideUntil,
            Integer pricePerDayCents,
            Integer dailyCapacity,
            @Schema(requiredMode = REQUIRED) boolean onlinePayment,
            UUID managerId,
            @Schema(requiredMode = REQUIRED) long version
    ) {}

    /**
     * Impostazioni dell'impianto. Sostituiscono tutte quelle di prima: un campo assente o {@code null} si toglie.
     *
     * @param seasonStart      primo giorno {@code MM-DD}, insieme all'ultimo
     * @param seasonEnd        ultimo giorno {@code MM-DD}
     * @param pricePerDayCents prezzo a persona al giorno, da 0 a 100000 centesimi (1000 €)
     * @param dailyCapacity    sciatori al giorno, da 1 a 100000
     */
    public record UpdateSkiResortSettingsRequest(
            @Pattern(regexp = MONTH_DAY, message = "Season start must be MM-DD")
            String seasonStart,
            @Pattern(regexp = MONTH_DAY, message = "Season end must be MM-DD")
            String seasonEnd,
            @Min(value = 0, message = "Price must be at least 0")
            @Max(value = 100000, message = "Price must be at most 100000 cents")
            Integer pricePerDayCents,
            @Min(value = 1, message = "Daily capacity must be at least 1")
            @Max(value = 100000, message = "Daily capacity must be at most 100000")
            Integer dailyCapacity
    ) {}

    /**
     * Apertura o chiusura decisa dal gestore; entrambi i campi {@code null} la tolgono.
     *
     * @param status {@code OPEN} o {@code CLOSED}
     * @param until  ultimo giorno compreso, al massimo tra un anno
     */
    public record SkiResortOverrideRequest(SkiResortStatus status, LocalDate until) {}

    /**
     * Disponibilità di un giorno.
     *
     * @param date            giorno
     * @param open            {@code true} se l'impianto risulta aperto
     * @param availablePasses skipass ancora disponibili, anche se è chiuso
     */
    public record SkiDayResponse(
            @Schema(requiredMode = REQUIRED) LocalDate date,
            @Schema(requiredMode = REQUIRED) boolean open,
            @Schema(requiredMode = REQUIRED) int availablePasses
    ) {}

    /**
     * Disponibilità di un intervallo.
     *
     * @param resortId        impianto
     * @param from            primo giorno
     * @param to              ultimo giorno, compreso
     * @param skiers          sciatori su cui è calcolato il totale
     * @param days            un elemento per giorno, in ordine di data
     * @param totalPriceCents prezzo attuale × giorni × sciatori, {@code null} se l'impianto non ha un prezzo; è una stima,
     *                        fa fede il totale copiato sullo skipass
     */
    public record SkiPassAvailabilityResponse(
            @Schema(requiredMode = REQUIRED) UUID resortId,
            @Schema(requiredMode = REQUIRED) LocalDate from,
            @Schema(requiredMode = REQUIRED) LocalDate to,
            @Schema(requiredMode = REQUIRED) int skiers,
            @Schema(requiredMode = REQUIRED) List<SkiDayResponse> days,
            Integer totalPriceCents
    ) {}

    /**
     * Prenotazione di uno skipass. Le date le valida il service, con lo stesso motivo delle prenotazioni dei rifugi: un
     * ritentativo arrivato dopo il primo giorno deve ricevere lo skipass già creato.
     *
     * @param resortId impianto
     * @param firstDay primo giorno
     * @param lastDay  ultimo giorno compreso, al massimo 7 giorni in tutto
     * @param skiers   sciatori, da 1 a 10
     */
    public record BookSkiPassRequest(
            @NotNull(message = "Resort ID is required")
            UUID resortId,
            @NotNull(message = "First day is required")
            LocalDate firstDay,
            @NotNull(message = "Last day is required")
            LocalDate lastDay,
            @NotNull(message = "Number of skiers is required")
            @Min(value = 1, message = "Must book at least 1 ski pass")
            @Max(value = 10, message = "Single booking cannot exceed 10 skiers")
            Integer skiers
    ) {}

    /**
     * Scelta del metodo di pagamento.
     *
     * @param method carta o PayPal
     */
    public record StartSkiPassCheckoutRequest(
            @NotNull(message = "Payment method is required")
            PaymentMethod method
    ) {}

    /**
     * Skipass prenotato.
     *
     * @param id               identificativo
     * @param resortId         impianto
     * @param resortName       nome dell'impianto
     * @param firstDay         primo giorno
     * @param lastDay          ultimo giorno, compreso
     * @param skiers           sciatori
     * @param status           stato
     * @param cancellable      {@code true} se oggi si può annullare
     * @param totalPriceCents  totale copiato alla prenotazione, {@code null} se l'impianto non aveva un prezzo
     * @param paymentMethod    metodo scelto, {@code null} finché non si sceglie o se non si paga online
     * @param checkoutUrl      pagina di pagamento, solo con stato {@code PENDING_PAYMENT} e un metodo scelto
     * @param paymentExpiresAt scadenza del pagamento, solo con stato {@code PENDING_PAYMENT}
     * @param paidOnline       {@code true} se è stato pagato online; se è annullato, è stato o sarà rimborsato
     */
    public record SkiPassResponse(
            @Schema(requiredMode = REQUIRED) UUID id,
            @Schema(requiredMode = REQUIRED) UUID resortId,
            @Schema(requiredMode = REQUIRED) String resortName,
            @Schema(requiredMode = REQUIRED) LocalDate firstDay,
            @Schema(requiredMode = REQUIRED) LocalDate lastDay,
            @Schema(requiredMode = REQUIRED) int skiers,
            @Schema(requiredMode = REQUIRED) SkiPassStatus status,
            @Schema(requiredMode = REQUIRED) boolean cancellable,
            Integer totalPriceCents,
            PaymentMethod paymentMethod,
            String checkoutUrl,
            Instant paymentExpiresAt,
            @Schema(requiredMode = REQUIRED) boolean paidOnline
    ) {}
}
