// Visibilità di un posto dei funghi, scelta da chi lo segnala.
package it.unical.geosentinel.mushroom.domain;

/**
 * Chi può vedere un posto. Salvata come stringa, con un CHECK nel DDL.
 */
public enum SpotVisibility {
    /** Solo chi l'ha segnalato (un diario). */
    PRIVATE,
    /** Tutti gli utenti autenticati, finché un gestore del parco non lo nasconde. */
    PUBLIC
}
