// Repository Spring Data JPA del catalogo delle specie di funghi, in sola lettura per l'applicazione.
package it.unical.geosentinel.mushroom.infrastructure.persistence;

import it.unical.geosentinel.mushroom.domain.MushroomSpecies;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

/**
 * Accesso alla tabella mushroom_species.
 */
public interface MushroomSpeciesRepository extends JpaRepository<MushroomSpecies, String> {
    /** @return tutte le specie in ordine di nome scientifico */
    List<MushroomSpecies> findAllByOrderByScientificNameAsc();

    /**
     * Cerca una specie per nome scientifico senza badare a maiuscole e minuscole (serve al riconoscimento di M14).
     *
     * @param scientificName nome scientifico
     * @return la specie, se esiste
     */
    Optional<MushroomSpecies> findByScientificNameIgnoreCase(String scientificName);
}
