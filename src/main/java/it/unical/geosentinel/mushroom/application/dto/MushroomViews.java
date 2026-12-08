// Oggetti di trasferimento tra controller e service della feature dei funghi: il comando di creazione di un posto,
// che contiene già la geometria JTS, e le viste restituite dai service, senza entità né geometrie JTS.
package it.unical.geosentinel.mushroom.application.dto;

import it.unical.geosentinel.mushroom.domain.Edibility;
import it.unical.geosentinel.mushroom.domain.MushroomSpecies;
import it.unical.geosentinel.mushroom.domain.MushroomSpot;
import it.unical.geosentinel.mushroom.domain.SpotVisibility;
import it.unical.geosentinel.shared.web.geo.GeoPointDto;
import it.unical.geosentinel.shared.web.geo.GeometryMapper;
import org.locationtech.jts.geom.Point;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Contenitore dei record usati dai service dei funghi.
 */
public final class MushroomViews {
    private MushroomViews() {}

    /**
     * Specie del catalogo.
     */
    public record SpeciesView(String code, String scientificName, String commonNameIt, Edibility edibility,
                              int seasonFromMonth, int seasonToMonth, Integer altitudeMinM, Integer altitudeMaxM,
                              String habitat, List<String> lookalikeCodes, String source) {
        /**
         * @param s specie
         * @return la vista
         */
        public static SpeciesView from(MushroomSpecies s) {
            return new SpeciesView(s.getCode(), s.getScientificName(), s.getCommonNameIt(), s.getEdibility(),
                    s.getSeasonFromMonth(), s.getSeasonToMonth(), s.getAltitudeMinM(), s.getAltitudeMaxM(),
                    s.getHabitat(), s.getLookalikeCodes(), s.getSource());
        }
    }

    /**
     * Dati per creare un posto.
     *
     * @param location    posizione con SRID 4326
     * @param speciesCode specie del catalogo, facoltativa
     * @param foundOn     giorno del ritrovamento
     * @param note        nota facoltativa
     * @param visibility  visibilità scelta
     */
    public record CreateSpotCommand(Point location, String speciesCode, LocalDate foundOn, String note,
                                    SpotVisibility visibility) {}

    /**
     * Posto visto da un utente. Non contiene l'autore: {@code mine} dice solo se è dell'utente che chiede.
     *
     * @param hidden {@code true} se un gestore l'ha nascosto (lo vede solo chi l'ha segnalato)
     */
    public record SpotView(UUID id, GeoPointDto location, String speciesCode, LocalDate foundOn, String note,
                           SpotVisibility visibility, boolean mine, boolean hidden, Instant createdAt) {
        /**
         * @param s           posto
         * @param requesterId utente che chiede
         * @param geo         mapper delle geometrie
         * @return la vista
         */
        public static SpotView from(MushroomSpot s, UUID requesterId, GeometryMapper geo) {
            return new SpotView(s.getId(), geo.toDto(s.getLocation()), s.getSpeciesCode(), s.getFoundOn(), s.getNote(),
                    s.getVisibility(), s.getReporterId().equals(requesterId), s.isHidden(), s.getCreatedAt());
        }

        /**
         * @return {@code true} se il posto è pubblico e non nascosto; altrimenti è il diario del proprietario, l'unico
         *         che lo vede, e ne mostra solo i post
         */
        public boolean shared() {
            return visibility == SpotVisibility.PUBLIC && !hidden;
        }
    }
}
