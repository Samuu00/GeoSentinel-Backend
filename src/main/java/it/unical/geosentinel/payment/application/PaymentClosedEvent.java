// Evento pubblicato quando un pagamento si chiude (scaduto o rimborsato), nella stessa transazione del
// cambio di stato.
package it.unical.geosentinel.payment.application;

import it.unical.geosentinel.payment.domain.PaymentTarget;

/**
 * Il pagamento si è chiuso senza incasso, o è stato rimborsato: la prenotazione va annullata.
 *
 * @param target prenotazione a cui si riferiva
 */
public record PaymentClosedEvent(PaymentTarget target) {}
