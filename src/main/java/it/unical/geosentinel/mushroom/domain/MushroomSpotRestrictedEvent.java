// Evento pubblicato quando un posto smette di essere visibile agli altri (reso privato o nascosto dal gestore): la
// feature media sposta le foto su chiavi nuove, così gli URL firmati già rilasciati smettono di funzionare.
package it.unical.geosentinel.mushroom.domain;

import java.util.UUID;

/**
 * Il posto non è più visibile agli altri utenti.
 *
 * @param spotId id del posto
 */
public record MushroomSpotRestrictedEvent(UUID spotId) {
}
