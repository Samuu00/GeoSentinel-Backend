// Entità JPA di un pagamento (tabella payments). Dopo la creazione non si modifica attraverso l'entità: i
// cambi di stato passano dagli UPDATE condizionali di PaymentRepository.
package it.unical.geosentinel.payment.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Pagamento di una prenotazione. Non estende {@code AuditableEntity}: {@code created_by} terrebbe l'id
 * dell'utente anche dopo la cancellazione dell'account, quando {@code user_id} diventa {@code NULL}.
 */
@Entity
@Table(name = "payments")
public class Payment {
    @Id
    @GeneratedValue
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;
    /** Chi paga; {@code null} dopo la cancellazione dell'account. */
    @Column(name = "user_id")
    private UUID userId;
    @Enumerated(EnumType.STRING)
    @Column(name = "target_type", nullable = false, updatable = false, length = 20)
    private PaymentTargetType targetType;
    @Column(name = "target_id", nullable = false, updatable = false)
    private UUID targetId;
    @Enumerated(EnumType.STRING)
    @Column(name = "provider", nullable = false, updatable = false, length = 20)
    private PaymentProviderName provider;
    /** Metodo scelto; {@code null} finché non si sceglie. */
    @Enumerated(EnumType.STRING)
    @Column(name = "method", length = 10)
    private PaymentMethod method;
    /** Numero della scelta corrente: a ogni tentativo corrisponde al massimo una sessione presso il provider. */
    @Column(name = "checkout_attempt", nullable = false)
    private int checkoutAttempt;
    /** Id della sessione presso il provider; {@code null} finché non è stata creata. */
    @Column(name = "provider_ref")
    private String providerRef;
    /** Pagina di pagamento, salvata per restituire la stessa ai ritentativi. */
    @Column(name = "checkout_url", columnDefinition = "text")
    private String checkoutUrl;
    @Column(name = "amount_cents", nullable = false, updatable = false)
    private int amountCents;
    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private PaymentStatus status;
    /** Scadenza, fissata alla creazione e mai ricalcolata: quella inviata a Stripe ne deriva e deve restare identica a ogni ritentativo. */
    @Column(name = "expires_at", nullable = false, updatable = false)
    private Instant expiresAt;
    @Column(name = "paid_at")
    private Instant paidAt;
    @Column(name = "refunded_at")
    private Instant refundedAt;
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    /** Costruttore richiesto da JPA. */
    protected Payment() {}

    /**
     * Crea un pagamento in attesa.
     *
     * @param userId      chi paga
     * @param target      prenotazione da pagare
     * @param amountCents importo in centesimi, positivo
     * @param createdAt   istante di creazione
     * @param expiresAt   scadenza
     */
    public Payment(UUID userId, PaymentTarget target, int amountCents, Instant createdAt, Instant expiresAt) {
        if (amountCents <= 0) {
            throw new IllegalArgumentException("amountCents must be positive");
        }
        this.userId = Objects.requireNonNull(userId, "userId cannot be null");
        this.targetType = target.type();
        this.targetId = target.id();
        this.provider = PaymentProviderName.STRIPE;
        this.amountCents = amountCents;
        this.status = PaymentStatus.PENDING;
        this.createdAt = Objects.requireNonNull(createdAt, "createdAt cannot be null");
        this.expiresAt = Objects.requireNonNull(expiresAt, "expiresAt cannot be null");
    }

    /** @return la prenotazione a cui si riferisce */
    public PaymentTarget target() { return new PaymentTarget(targetType, targetId); }

    public UUID getId() { return id; }
    public UUID getUserId() { return userId; }
    public UUID getTargetId() { return targetId; }
    public PaymentMethod getMethod() { return method; }
    public int getCheckoutAttempt() { return checkoutAttempt; }
    public String getProviderRef() { return providerRef; }
    public String getCheckoutUrl() { return checkoutUrl; }
    public int getAmountCents() { return amountCents; }
    public PaymentStatus getStatus() { return status; }
    public Instant getExpiresAt() { return expiresAt; }
    public Instant getPaidAt() { return paidAt; }
    public Instant getRefundedAt() { return refundedAt; }
    public Instant getCreatedAt() { return createdAt; }
}
