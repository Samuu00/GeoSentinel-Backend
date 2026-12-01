// Entità JPA di uno skipass prenotato (tabella ski_pass_bookings): impianto, giorni consecutivi, sciatori e chiave di
// idempotenza con cui l'app può ripetere la richiesta senza creare doppioni.
package it.unical.geosentinel.ski.domain;

import it.unical.geosentinel.shared.domain.AuditableEntity;
import it.unical.geosentinel.shared.domain.exception.BusinessRuleViolationException;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.UUID;

/**
 * Skipass per alcuni giorni consecutivi, estremi compresi. I dati non si modificano: si può solo annullare.
 */
@Entity
@Table(name = "ski_pass_bookings")
public class SkiPassBooking extends AuditableEntity {
    /** Durata massima in giorni. */
    public static final int MAX_DAYS = 7;
    /** Sciatori al massimo per prenotazione. */
    public static final int MAX_SKIERS = 10;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "resort_id", nullable = false, updatable = false)
    private SkiResort resort;
    @Column(name = "user_id", nullable = false, updatable = false)
    private UUID userId;
    @Column(name = "first_day", nullable = false, updatable = false)
    private LocalDate firstDay;
    /** Ultimo giorno, compreso. */
    @Column(name = "last_day", nullable = false, updatable = false)
    private LocalDate lastDay;
    @Column(name = "skiers", nullable = false, updatable = false)
    private short skiers;
    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private SkiPassStatus status;
    /** Totale copiato dal prezzo dell'impianto alla prenotazione e mai ricalcolato. */
    @Column(name = "total_price_cents", updatable = false)
    private Integer totalPriceCents;
    /** Chiave di idempotenza del client, unica per utente. */
    @Column(name = "idempotency_key", nullable = false, updatable = false)
    private UUID idempotencyKey;

    /** Costruttore richiesto da JPA. */
    protected SkiPassBooking() {}

    /**
     * Crea uno skipass confermato. Giorni aperti e posti liberi li controlla il service, con l'impianto bloccato.
     *
     * @param resort         impianto
     * @param userId         utente che prenota
     * @param idempotencyKey chiave di idempotenza inviata dal client
     * @param firstDay       primo giorno
     * @param lastDay        ultimo giorno, compreso
     * @param skiers         sciatori
     * @throws BusinessRuleViolationException se giorni o sciatori non sono validi
     */
    public SkiPassBooking(SkiResort resort, UUID userId, UUID idempotencyKey, LocalDate firstDay, LocalDate lastDay, int skiers) {
        this.resort = Objects.requireNonNull(resort, "resort cannot be null");
        this.userId = Objects.requireNonNull(userId, "userId cannot be null");
        this.idempotencyKey = Objects.requireNonNull(idempotencyKey, "idempotencyKey cannot be null");
        long days = ChronoUnit.DAYS.between(firstDay, lastDay) + 1;
        if (days < 1 || days > MAX_DAYS) {
            throw new BusinessRuleViolationException("A ski pass must cover from 1 to " + MAX_DAYS + " consecutive days");
        }
        if (skiers < 1 || skiers > MAX_SKIERS) {
            throw new BusinessRuleViolationException("Skiers must be between 1 and " + MAX_SKIERS);
        }
        this.firstDay = firstDay;
        this.lastDay = lastDay;
        this.skiers = (short) skiers;
        this.status = SkiPassStatus.CONFIRMED;
        this.totalPriceCents = resort.totalPriceCents(days, skiers);
    }

    /** @return {@code true} se una richiesta arrivata con la stessa chiave chiede le stesse cose */
    public boolean isSameRequest(UUID resortId, LocalDate firstDay, LocalDate lastDay, int skiers) {
        return resort.getId().equals(resortId) && this.firstDay.equals(firstDay) && this.lastDay.equals(lastDay)
                && this.skiers == skiers;
    }

    /** Mette lo skipass appena creato in attesa del pagamento online. */
    public void awaitPayment() { this.status = SkiPassStatus.PENDING_PAYMENT; }

    /** Conferma lo skipass pagato; non fa nulla se non era in attesa. */
    public void confirmPayment() {
        if (status == SkiPassStatus.PENDING_PAYMENT) {
            status = SkiPassStatus.CONFIRMED;
        }
    }

    /** Annulla senza guardare la data: pagamento scaduto o rimborsato, o account cancellato. */
    public void close() { this.status = SkiPassStatus.CANCELLED; }

    /**
     * Uno skipass in attesa di pagamento si annulla sempre, uno confermato prima del primo giorno. Il primo giorno stesso
     * solo se l'impianto non è aperto: chi ha pagato non perde lo skipass per una chiusura decisa la mattina.
     *
     * @param today oggi
     * @return {@code true} se si può annullare
     */
    public boolean isCancellable(LocalDate today) {
        return switch (status) {
            case PENDING_PAYMENT -> true;
            case CONFIRMED -> today.isBefore(firstDay) || today.equals(firstDay) && !resort.statusOn(today).isOpen();
            case CANCELLED -> false;
        };
    }

    /**
     * @param today oggi
     * @throws BusinessRuleViolationException se non si può più annullare
     */
    public void requireCancellable(LocalDate today) {
        if (!isCancellable(today)) {
            throw new BusinessRuleViolationException("Cannot cancel a ski pass once its first day has started");
        }
    }

    public SkiResort getResort() { return resort; }
    public UUID getUserId() { return userId; }
    public LocalDate getFirstDay() { return firstDay; }
    public LocalDate getLastDay() { return lastDay; }
    public int getSkiers() { return skiers; }
    public SkiPassStatus getStatus() { return status; }
    public Integer getTotalPriceCents() { return totalPriceCents; }
}
