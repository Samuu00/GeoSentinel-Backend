// Oggetti di trasferimento tra controller e service della feature dei funghi: il comando di creazione di un posto,
// che contiene già la geometria JTS, e le viste restituite dai service, senza entità né geometrie JTS.
package it.unical.geosentinel.mushroom.application.dto;

import it.unical.geosentinel.mushroom.domain.Edibility;
import it.unical.geosentinel.mushroom.domain.MushroomDanger;
import it.unical.geosentinel.mushroom.domain.MushroomModel;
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

    /**
     * Versione registrata del modello, per l'amministratore.
     *
     * @param classCount numero delle classi
     */
    public record ModelSummaryView(String version, String sha256, long sizeBytes, int classCount, float threshold,
                                   boolean active, Instant createdAt) {
        /**
         * @param m versione del modello
         * @return la vista
         */
        public static ModelSummaryView from(MushroomModel m) {
            return new ModelSummaryView(m.getVersion(), m.getSha256(), m.getSizeBytes(), m.getClasses().size(),
                    m.getThreshold(), m.isActive(), m.getCreatedAt());
        }
    }

    /**
     * Preparazione della foto prima del modello: lato corto a {@code resize}, ritaglio centrale
     * {@code width × height}, poi {@code (valore / 255 - mean) / std} per canale RGB.
     */
    public record ModelInputView(int width, int height, int resize, List<Float> mean, List<Float> std) {}

    /**
     * Scheda di una classe del modello. Non contiene la commestibilità: solo la pericolosità.
     *
     * @param commonNameIt nome comune, {@code null} se la fonte non lo dà
     * @param danger       {@code TOXIC}, {@code DEADLY} o {@code null} (non tossica o non valutata)
     * @param inCatalogue  {@code true} se la specie ha la scheda completa del catalogo
     */
    public record ModelClassView(String code, String scientificName, String commonNameIt, MushroomDanger danger,
                                 List<String> lookalikeCodes, boolean inCatalogue, String source) {
        /**
         * @param s specie
         * @return la scheda
         */
        public static ModelClassView from(MushroomSpecies s) {
            return new ModelClassView(s.getCode(), s.getScientificName(), s.getCommonNameIt(),
                    MushroomDanger.of(s.getEdibility()), s.getLookalikeCodes(), s.isInCatalogue(), s.getSource());
        }
    }

    /**
     * Modello attivo, per l'app.
     *
     * @param modelUrl URL firmato e temporaneo da cui scaricare il file ONNX
     * @param classes  schede delle classi, nell'ordine dell'uscita del modello
     */
    public record CurrentModelView(String version, String modelUrl, String sha256, long sizeBytes,
                                   ModelInputView input, float threshold, List<ModelClassView> classes) {}
}
