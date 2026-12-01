// Stato di un impianto in un giorno, con il motivo. Si calcola e non si salva.
package it.unical.geosentinel.ski.domain;

/**
 * Stato calcolato di un impianto.
 *
 * @param status stato
 * @param reason motivo
 */
public record ResortStatus(SkiResortStatus status, StatusReason reason) {
    /** @return {@code true} solo se risulta aperto */
    public boolean isOpen() { return status == SkiResortStatus.OPEN; }
}
