// Pericolosità di una classe del modello di riconoscimento, come la espone GET /mushroom-models/current. È un enum a
// parte e non Edibility: da quella rotta la commestibilità non deve uscire mai, nemmeno come valore possibile.
package it.unical.geosentinel.mushroom.domain;

/**
 * Pericolosità di una specie secondo la fonte citata; assente ({@code null}) se la specie non è tossica secondo il
 * catalogo o se nessuna fonte l'ha valutata.
 */
public enum MushroomDanger {
    /** Tossica: provoca un'intossicazione. */
    TOXIC,
    /** Mortale. */
    DEADLY;

    /**
     * @param edibility commestibilità della specie, anche {@code null}
     * @return la pericolosità, oppure {@code null} se la specie non è tossica né mortale
     */
    public static MushroomDanger of(Edibility edibility) {
        if (edibility == null) {
            return null;
        }
        return switch (edibility) {
            case TOXIC -> TOXIC;
            case DEADLY -> DEADLY;
            case EDIBLE, NOT_EDIBLE -> null;
        };
    }
}
