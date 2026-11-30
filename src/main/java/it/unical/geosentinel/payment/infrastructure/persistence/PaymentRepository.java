// Repository Spring Data JPA dei pagamenti. I cambi di stato sono UPDATE condizionali: il numero di righe
// dice se lo stato è cambiato davvero o se è arrivata prima un'altra richiesta.
package it.unical.geosentinel.payment.infrastructure.persistence;

import it.unical.geosentinel.payment.domain.Payment;
import it.unical.geosentinel.payment.domain.PaymentMethod;
import it.unical.geosentinel.payment.domain.PaymentStatus;
import it.unical.geosentinel.payment.domain.PaymentTargetType;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Accesso ai dati della tabella payments.
 */
public interface PaymentRepository extends JpaRepository<Payment, UUID> {
    /** Pagamento di una prenotazione. */
    Optional<Payment> findByTargetTypeAndTargetId(PaymentTargetType targetType, UUID targetId);

    /** Pagamenti di più prenotazioni, per non fare una query per riga negli elenchi. */
    List<Payment> findByTargetTypeAndTargetIdIn(PaymentTargetType targetType, Collection<UUID> targetIds);

    /** Pagamenti in certi stati, dal più vecchio. */
    List<Payment> findByStatusInOrderByExpiresAt(Collection<PaymentStatus> statuses, Limit limit);

    /**
     * Registra la scelta del metodo prima di creare la sessione, solo se non ce n'è una e nessun'altra richiesta ha
     * scelto nel frattempo. Aumenta il tentativo: la chiave di idempotenza verso il provider vale così per un metodo solo.
     *
     * @param attempt tentativo letto dal chiamante
     * @return 1 se registrata
     */
    @Modifying
    @Transactional
    @Query("""
            update Payment p set p.method = :method, p.checkoutAttempt = p.checkoutAttempt + 1
            where p.id = :id and p.status = PENDING and p.providerRef is null and p.checkoutAttempt = :attempt
            """)
    int chooseMethod(@Param("id") UUID id, @Param("attempt") int attempt, @Param("method") PaymentMethod method);

    /**
     * Salva la sessione appena creata, solo se il pagamento è ancora in attesa, senza sessione e fermo alla scelta per
     * cui è stata creata.
     *
     * @return 1 se salvata
     */
    @Modifying
    @Transactional
    @Query("""
            update Payment p set p.providerRef = :ref, p.checkoutUrl = :url
            where p.id = :id and p.status = PENDING and p.providerRef is null and p.checkoutAttempt = :attempt
            """)
    int attachSession(@Param("id") UUID id, @Param("attempt") int attempt, @Param("ref") String ref, @Param("url") String url);

    /**
     * Toglie una sessione chiusa presso il provider, solo se è ancora quella salvata: il metodo torna da scegliere. Il
     * tentativo aumenta, altrimenti con la stessa chiave il provider restituirebbe di nuovo la sessione chiusa.
     */
    @Modifying
    @Transactional
    @Query("""
            update Payment p set p.providerRef = null, p.checkoutUrl = null, p.method = null,
                p.checkoutAttempt = p.checkoutAttempt + 1
            where p.id = :id and p.status = PENDING and p.providerRef = :ref
            """)
    void dropSession(@Param("id") UUID id, @Param("ref") String ref);

    /** PENDING → PAID. */
    @Modifying
    @Query("update Payment p set p.status = PAID, p.paidAt = :now where p.id = :id and p.status = PENDING")
    int markPaid(@Param("id") UUID id, @Param("now") Instant now);

    /** PENDING o CLOSING → EXPIRED, con la sessione che il chiamante ha chiuso. */
    @Modifying
    @Query("update Payment p set p.status = EXPIRED where p.id = :id and p.status = :from and p.providerRef = :ref")
    int markExpired(@Param("id") UUID id, @Param("from") PaymentStatus from, @Param("ref") String ref);

    /** PENDING o CLOSING → EXPIRED, solo se non c'è una sessione: nessuno può pagare. */
    @Modifying
    @Query("update Payment p set p.status = EXPIRED where p.id = :id and p.status = :from and p.providerRef is null")
    int markExpiredWithoutSession(@Param("id") UUID id, @Param("from") PaymentStatus from);

    /** CLOSING → REFUNDED. */
    @Modifying
    @Query("""
            update Payment p set p.status = REFUNDED, p.paidAt = coalesce(p.paidAt, :now), p.refundedAt = :now
            where p.id = :id and p.status = CLOSING
            """)
    int markRefunded(@Param("id") UUID id, @Param("now") Instant now);

    /** PENDING o PAID → CLOSING. Blocca la riga fino alla fine della transazione. */
    @Modifying
    @Query("""
            update Payment p set p.status = CLOSING
            where p.targetType = :type and p.targetId in :ids and p.status in (PENDING, PAID)
            """)
    int requestClose(@Param("type") PaymentTargetType type, @Param("ids") Collection<UUID> ids);

    /** Stacca i pagamenti da un account cancellato. */
    @Modifying
    @Query("update Payment p set p.userId = null where p.userId = :userId")
    void detachUser(@Param("userId") UUID userId);
}
