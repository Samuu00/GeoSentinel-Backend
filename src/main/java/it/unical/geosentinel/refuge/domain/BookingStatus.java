// Enum dello stato di una prenotazione in un rifugio. Una prenotazione nasce confermata, oppure in
// attesa di pagamento se si paga online (M11). Entrambe occupano posti; CANCELLED li libera.
package it.unical.geosentinel.refuge.domain;

/**
 * Stato di una prenotazione.
 */
public enum BookingStatus {
    /** In attesa del pagamento online: occupa già i posti letto, altrimenti due persone pagherebbero lo stesso. */
    PENDING_PAYMENT,
    /** Prenotazione valida: i suoi ospiti occupano posti letto. */
    CONFIRMED,
    /** Prenotazione annullata: non occupa più posti. */
    CANCELLED
}
