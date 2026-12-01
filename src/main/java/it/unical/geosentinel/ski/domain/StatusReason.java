// Enum del motivo per cui un impianto risulta aperto o chiuso.
package it.unical.geosentinel.ski.domain;

/**
 * Da dove viene lo stato di un impianto.
 */
public enum StatusReason {
    /** Dalle date della stagione. */
    SEASON,
    /** Da una decisione del gestore ancora valida. */
    MANAGER,
    /** Nessuna stagione impostata. */
    NOT_CONFIGURED
}
