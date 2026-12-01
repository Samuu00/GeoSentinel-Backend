// DTO che rappresenta un'area in formato GeoJSON (tipo Polygon), usato dall'API per l'area degli impianti sciistici.
// Le posizioni sono coppie [longitudine, latitudine].
package it.unical.geosentinel.shared.web.geo;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

/**
 * Geometria GeoJSON Polygon, validata nel costruttore come {@link GeoJsonLineString}.
 *
 * @param type        sempre {@value #TYPE}
 * @param coordinates anelli chiusi di posizioni {@code [lon, lat]}; il primo è il contorno esterno
 */
public record GeoJsonPolygon(
        @Schema(requiredMode = REQUIRED) String type,
        @Schema(requiredMode = REQUIRED) List<List<List<Double>>> coordinates
) {
    /** Valore obbligatorio del campo {@code type}. */
    public static final String TYPE = "Polygon";

    /**
     * Valida tipo e anelli e rende immutabili le liste.
     *
     * @throws IllegalArgumentException se il tipo non è Polygon o un anello non è chiuso, ha meno di quattro posizioni o
     *                                  una posizione fuori dai limiti
     */
    public GeoJsonPolygon {
        if (!TYPE.equals(type)) {
            throw new IllegalArgumentException("type must be \"" + TYPE + "\"");
        }
        if (coordinates == null || coordinates.isEmpty()) {
            throw new IllegalArgumentException("A Polygon requires at least one ring");
        }
        // Le posizioni di ogni anello seguono le stesse regole di una LineString, che fa anche la copia difensiva.
        coordinates = coordinates.stream().map(ring -> GeoJsonLineString.of(ring).coordinates()).toList();
        for (List<List<Double>> ring : coordinates) {
            if (ring.size() < 4 || !ring.getFirst().equals(ring.getLast())) {
                throw new IllegalArgumentException("Each ring must be closed and have at least four positions");
            }
        }
    }

    /**
     * Crea un poligono con il solo contorno esterno.
     *
     * @param ring anello chiuso di posizioni {@code [lon, lat]}
     * @return la geometria validata
     */
    public static GeoJsonPolygon of(List<List<Double>> ring) {
        return new GeoJsonPolygon(TYPE, List.of(ring));
    }
}
