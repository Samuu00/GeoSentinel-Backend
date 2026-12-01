// Repository Spring Data JPA degli skipass prenotati, con l'occupazione di un impianto giorno per giorno.
package it.unical.geosentinel.ski.infrastructure.persistence;

import it.unical.geosentinel.ski.domain.SkiPassBooking;
import it.unical.geosentinel.ski.domain.SkiPassStatus;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Accesso ai dati della tabella ski_pass_bookings.
 */
public interface SkiPassBookingRepository extends JpaRepository<SkiPassBooking, UUID> {
    /**
     * Sciatori di ogni giorno dell'intervallo, contando gli skipass confermati e quelli in attesa di pagamento.
     *
     * @param resortId impianto
     * @param from     primo giorno
     * @param to       ultimo giorno, compreso
     * @return un numero per ogni giorno, in ordine di data
     */
    @Query(value = """
            SELECT CAST(COALESCE(SUM(b.skiers), 0) AS integer)
            FROM generate_series(CAST(:from AS date), CAST(:to AS date), INTERVAL '1 day') AS d(day)
            LEFT JOIN ski_pass_bookings b ON b.resort_id = :resortId
                AND b.status IN ('CONFIRMED', 'PENDING_PAYMENT')
                AND b.first_day <= d.day
                AND b.last_day >= d.day
            GROUP BY d.day
            ORDER BY d.day
            """, nativeQuery = true)
    List<Integer> skiersPerDay(@Param("resortId") UUID resortId, @Param("from") LocalDate from, @Param("to") LocalDate to);

    /** Ultimo giorno venduto di un impianto, per sapere fin dove controllare l'occupazione. */
    @Query(value = "SELECT MAX(last_day) FROM ski_pass_bookings WHERE resort_id = :resortId AND status IN ('CONFIRMED', 'PENDING_PAYMENT')", nativeQuery = true)
    Optional<LocalDate> lastActiveDay(@Param("resortId") UUID resortId);

    /** Skipass solo tra quelli dell'utente: quello di un altro risulta inesistente. */
    @EntityGraph(attributePaths = "resort")
    Optional<SkiPassBooking> findByIdAndUserId(UUID id, UUID userId);

    /** Skipass già creato con una chiave di idempotenza. */
    Optional<SkiPassBooking> findByUserIdAndIdempotencyKey(UUID userId, UUID idempotencyKey);

    /** Skipass dell'utente, con l'impianto nella stessa query. */
    @EntityGraph(attributePaths = "resort")
    Page<SkiPassBooking> findByUserId(UUID userId, Pageable pageable);

    /** Skipass dell'utente in certi stati, per la cancellazione dell'account. */
    @EntityGraph(attributePaths = "resort")
    List<SkiPassBooking> findByUserIdAndStatusIn(UUID userId, Collection<SkiPassStatus> statuses);

    /** Skipass attivi non ancora finiti, per il limite per utente. */
    long countByUserIdAndStatusInAndLastDayGreaterThanEqual(UUID userId, Collection<SkiPassStatus> statuses, LocalDate day);
}
