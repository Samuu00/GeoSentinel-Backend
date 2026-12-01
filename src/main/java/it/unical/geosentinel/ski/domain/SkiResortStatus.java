// Enum dello stato di un impianto sciistico in un giorno. OPEN e CLOSED si usano anche per lo stato deciso dal gestore.
package it.unical.geosentinel.ski.domain;

/**
 * Stato indicativo di un impianto: non esiste un dato in tempo reale sulla neve.
 */
public enum SkiResortStatus {
    /** Aperto. */
    OPEN,
    /** Chiuso. */
    CLOSED,
    /** Non si conosce: il gestore non ha impostato la stagione. */
    UNKNOWN
}
