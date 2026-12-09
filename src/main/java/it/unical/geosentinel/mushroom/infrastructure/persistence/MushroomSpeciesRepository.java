// Repository Spring Data JPA delle specie di funghi (catalogo e schede ridotte), in sola lettura per l'applicazione.
package it.unical.geosentinel.mushroom.infrastructure.persistence;

import it.unical.geosentinel.mushroom.domain.MushroomSpecies;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

/**
 * Accesso alla tabella mushroom_species.
 */
public interface MushroomSpeciesRepository extends JpaRepository<MushroomSpecies, String> {
    /** @return le specie del catalogo (senza le schede ridotte) in ordine di nome scientifico */
    List<MushroomSpecies> findAllByInCatalogueTrueOrderByScientificNameAsc();

    /**
     * @param code codice della specie
     * @return {@code true} se la specie è nel catalogo (una scheda ridotta non conta)
     */
    boolean existsByCodeAndInCatalogueTrue(String code);
}
