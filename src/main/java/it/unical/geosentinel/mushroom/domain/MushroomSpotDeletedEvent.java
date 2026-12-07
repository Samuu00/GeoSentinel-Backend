// Evento pubblicato quando si cancella un posto dei funghi: la feature media cancella le sue foto nella stessa
// transazione. Con un evento la feature mushroom non dipende da media, che invece usa MushroomSpotService.
package it.unical.geosentinel.mushroom.domain;

import java.util.UUID;

/**
 * Un posto è stato cancellato (dal proprietario o da un ADMIN).
 *
 * @param spotId id del posto
 */
public record MushroomSpotDeletedEvent(UUID spotId) {
}
