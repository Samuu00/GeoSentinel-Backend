// Commestibilità di una specie di funghi secondo la fonte citata nel catalogo. L'app la mostra solo insieme
// all'avviso di far controllare ogni fungo da un esperto.
package it.unical.geosentinel.mushroom.domain;

/**
 * Commestibilità di una specie. Salvata come stringa, con un CHECK nel DDL.
 */
public enum Edibility {
    /** Commestibile secondo la fonte (L.R. Calabria 30/2001). */
    EDIBLE,
    /** Non commestibile, ma non tossica. */
    NOT_EDIBLE,
    /** Tossica: provoca un'intossicazione. */
    TOXIC,
    /** Mortale. */
    DEADLY
}
