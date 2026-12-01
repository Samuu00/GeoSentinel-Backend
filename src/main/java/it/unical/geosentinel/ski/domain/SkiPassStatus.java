// Enum degli stati di uno skipass prenotato.
package it.unical.geosentinel.ski.domain;

/**
 * Stato di uno skipass. I primi due occupano posti.
 */
public enum SkiPassStatus {
    /** In attesa del pagamento online. */
    PENDING_PAYMENT,
    /** Confermato. */
    CONFIRMED,
    /** Annullato. */
    CANCELLED
}
