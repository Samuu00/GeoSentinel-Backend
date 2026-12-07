// Repository Spring Data JPA dei posti dei funghi. Le ricerche geografiche usano il tipo geography (metri) e l'indice
// GiST idx_mushroom_spots_location_geog. Le modifiche sono UPDATE e DELETE condizionali, come le altre transizioni di
// stato del progetto: due richieste simultanee non si sovrascrivono e una riga sparita non dà un errore di Hibernate.
package it.unical.geosentinel.mushroom.infrastructure.persistence;

import it.unical.geosentinel.mushroom.domain.MushroomSpot;
import it.unical.geosentinel.mushroom.domain.SpotVisibility;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Accesso alle tabelle mushroom_spots e mushroom_spot_daily_counts.
 */
public interface MushroomSpotRepository extends JpaRepository<MushroomSpot, UUID> {
    /**
     * Posti visibili a un utente attorno a un punto, dal più vicino: i suoi in ogni stato, più quelli pubblici e non
     * nascosti degli altri.
     *
     * @param userId       utente che chiede
     * @param lon          longitudine del centro
     * @param lat          latitudine del centro
     * @param radiusMeters raggio in metri
     * @param limit        numero massimo di risultati
     * @return i posti trovati
     */
    @Query(value = """
            SELECT s.* FROM mushroom_spots s
            WHERE (s.reporter_id = :userId OR (s.visibility = 'PUBLIC' AND s.hidden_at IS NULL))
              AND ST_DWithin(s.location::geography, ST_SetSRID(ST_MakePoint(:lon, :lat), 4326)::geography, :radiusMeters)
            ORDER BY ST_Distance(s.location::geography, ST_SetSRID(ST_MakePoint(:lon, :lat), 4326)::geography) ASC
            LIMIT :limit
            """, nativeQuery = true)
    List<MushroomSpot> findVisibleNearby(@Param("userId") UUID userId, @Param("lon") double lon, @Param("lat") double lat,
                                         @Param("radiusMeters") double radiusMeters, @Param("limit") int limit);

    /**
     * @param reporterId autore
     * @param pageable   paginazione e ordinamento
     * @return i posti dell'utente
     */
    Page<MushroomSpot> findByReporterId(UUID reporterId, Pageable pageable);

    /**
     * Conta una creazione nel giorno dell'utente e restituisce il totale aggiornato. L'upsert è atomico: con due
     * richieste simultanee la seconda aspetta il lock della riga e legge il totale della prima. Se la transazione poi
     * fallisce (ad esempio per il limite superato), anche l'incremento si annulla.
     *
     * @param userId utente
     * @param day    giorno in Europe/Rome
     * @return le creazioni del giorno, compresa questa
     */
    @Query(value = """
            INSERT INTO mushroom_spot_daily_counts (user_id, day, created) VALUES (:userId, :day, 1)
            ON CONFLICT (user_id, day) DO UPDATE SET created = mushroom_spot_daily_counts.created + 1
            RETURNING created
            """, nativeQuery = true)
    int incrementDailyCount(@Param("userId") UUID userId, @Param("day") LocalDate day);

    /**
     * Cambia la visibilità di un posto dell'utente. Non tocca {@code hidden_at}: la decisione del gestore resta.
     *
     * @return 1 se il posto è dell'utente, 0 altrimenti
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE MushroomSpot s SET s.visibility = :visibility, s.updatedAt = :now, s.updatedBy = :userId "
            + "WHERE s.id = :id AND s.reporterId = :userId")
    int updateVisibility(@Param("id") UUID id, @Param("userId") UUID userId, @Param("visibility") SpotVisibility visibility,
                         @Param("now") Instant now);

    /**
     * Nasconde un posto solo se in quel momento è pubblico e non ancora nascosto: se il proprietario lo rende privato
     * nello stesso istante, l'UPDATE non tocca nulla.
     *
     * @return 1 se il posto è stato nascosto ora, 0 altrimenti
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE MushroomSpot s SET s.hiddenAt = :now, s.hiddenBy = :managerId, s.updatedAt = :now, s.updatedBy = :managerId "
            + "WHERE s.id = :id AND s.visibility = it.unical.geosentinel.mushroom.domain.SpotVisibility.PUBLIC AND s.hiddenAt IS NULL")
    int hideIfPublic(@Param("id") UUID id, @Param("managerId") UUID managerId, @Param("now") Instant now);

    /** @return 1 se il posto dell'utente è stato cancellato, 0 altrimenti */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("DELETE FROM MushroomSpot s WHERE s.id = :id AND s.reporterId = :userId")
    int deleteOwned(@Param("id") UUID id, @Param("userId") UUID userId);

    /** @return 1 se il posto è stato cancellato, 0 se non esisteva (cancellazione da ADMIN) */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("DELETE FROM MushroomSpot s WHERE s.id = :id")
    int deleteAny(@Param("id") UUID id);

    /**
     * Cancella tutti i posti di un utente (cancellazione dell'account).
     *
     * @param reporterId autore
     * @return quante righe sono state cancellate
     */
    @Modifying
    @Query("DELETE FROM MushroomSpot s WHERE s.reporterId = :reporterId")
    int deleteAllByReporter(@Param("reporterId") UUID reporterId);

    /**
     * Cancella i contatori giornalieri di un utente (cancellazione dell'account).
     *
     * @param userId utente
     */
    @Modifying
    @Query(value = "DELETE FROM mushroom_spot_daily_counts WHERE user_id = :userId", nativeQuery = true)
    void deleteDailyCountsOf(@Param("userId") UUID userId);

    /**
     * @param id posto
     * @return il posto con il lock in scrittura fino al commit
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT s FROM MushroomSpot s WHERE s.id = :id")
    Optional<MushroomSpot> findByIdForUpdate(@Param("id") UUID id);
}
