// Evento pubblicato quando un pagamento risulta incassato, nella stessa transazione del cambio di stato.
package it.unical.geosentinel.payment.application;

import it.unical.geosentinel.payment.domain.PaymentTarget;

/**
 * La prenotazione è stata pagata e va confermata.
 *
 * @param target prenotazione pagata
 */
public record PaymentSucceededEvent(PaymentTarget target) {}
