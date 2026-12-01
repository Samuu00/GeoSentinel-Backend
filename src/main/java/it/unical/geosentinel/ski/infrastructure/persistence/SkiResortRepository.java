// Repository Spring Data JPA degli impianti sciistici, con la lettura sotto lock e la ricerca attorno a un punto.
package it.unical.geosentinel.ski.infrastructure.persistence;

import it.unical.geosentinel.ski.domain.SkiResort;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Accesso ai dati della tabella ski_resorts.
 */
public interface SkiResortRepository extends JpaRepository<SkiResort, UUID> {
    /**
     * Legge l'impianto con {@code SELECT ... FOR UPDATE}: prenotazioni e modifiche dello stesso impianto si eseguono una
     * alla volta.
     *
     * @param id identificativo
     * @return l'impianto bloccato, se esiste
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT r FROM SkiResort r WHERE r.id = :id")
    Optional<SkiResort> findByIdForUpdate(@Param("id") UUID id);

    /**
     * Impianti entro un raggio da un punto, dal più vicino.
     *
     * @param lon          longitudine del centro
     * @param lat          latitudine del centro
     * @param radiusMeters raggio in metri
     * @param limit        numero massimo di risultati
     * @return gli impianti trovati
     */
    @Query(value = """
            SELECT r.* FROM ski_resorts r
            WHERE ST_DWithin(r.location::geography, ST_SetSRID(ST_MakePoint(:lon, :lat), 4326)::geography, :radiusMeters)
            ORDER BY ST_Distance(r.location::geography, ST_SetSRID(ST_MakePoint(:lon, :lat), 4326)::geography), r.id
            LIMIT :limit
            """, nativeQuery = true)
    List<SkiResort> findNearby(@Param("lon") double lon, @Param("lat") double lat, @Param("radiusMeters") double radiusMeters, @Param("limit") int limit);
}
