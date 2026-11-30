// Enum dello stato di un pagamento. I passaggi si fanno solo con gli UPDATE condizionali di
// PaymentRepository, così due richieste concorrenti non possono applicare entrambe un cambio di stato.
package it.unical.geosentinel.payment.domain;

/**
 * Stato di un pagamento.
 */
public enum PaymentStatus {
    /** In attesa: l'utente può ancora pagare, i posti sono tenuti. */
    PENDING,
    /** Pagato, confermato dal provider. */
    PAID,
    /** Annullamento chiesto: la sessione va chiusa, oppure il pagamento rimborsato, presso il provider. */
    CLOSING,
    /** Chiuso senza incasso. */
    EXPIRED,
    /** Rimborsato per intero. */
    REFUNDED
}
