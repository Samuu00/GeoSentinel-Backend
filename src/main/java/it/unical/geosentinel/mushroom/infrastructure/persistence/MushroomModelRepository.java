// Repository Spring Data JPA delle versioni del modello di riconoscimento dei funghi.
package it.unical.geosentinel.mushroom.infrastructure.persistence;

import it.unical.geosentinel.mushroom.domain.MushroomModel;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;

/**
 * Accesso alla tabella mushroom_models.
 */
public interface MushroomModelRepository extends JpaRepository<MushroomModel, String> {
    /** @return la versione attiva, se c'è */
    Optional<MushroomModel> findByActiveTrue();

    /**
     * Spegne la versione attiva, se è diversa da {@code version}. Va eseguita prima di {@link #activate}, altrimenti
     * l'indice unico parziale sulle versioni attive si viola.
     *
     * @param version versione che resta accesa
     * @return righe aggiornate
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE MushroomModel m SET m.active = false WHERE m.active = true AND m.version <> :version")
    int deactivateAllExcept(@Param("version") String version);

    /**
     * @param version versione da accendere
     * @return righe aggiornate: 0 se la versione non esiste
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE MushroomModel m SET m.active = true WHERE m.version = :version")
    int activate(@Param("version") String version);
}
