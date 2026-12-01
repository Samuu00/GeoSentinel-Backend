// Mapper MapStruct della feature ski: richieste REST verso i comandi, viste del service verso le risposte.
package it.unical.geosentinel.ski.web.dto;

import it.unical.geosentinel.ski.application.dto.SkiViews.SkiPassAvailabilityView;
import it.unical.geosentinel.ski.application.dto.SkiViews.SkiPassCommand;
import it.unical.geosentinel.ski.application.dto.SkiViews.SkiPassView;
import it.unical.geosentinel.ski.application.dto.SkiViews.SkiResortSettings;
import it.unical.geosentinel.ski.application.dto.SkiViews.SkiResortView;
import it.unical.geosentinel.ski.web.dto.SkiDtos.BookSkiPassRequest;
import it.unical.geosentinel.ski.web.dto.SkiDtos.SkiPassAvailabilityResponse;
import it.unical.geosentinel.ski.web.dto.SkiDtos.SkiPassResponse;
import it.unical.geosentinel.ski.web.dto.SkiDtos.SkiResortResponse;
import it.unical.geosentinel.ski.web.dto.SkiDtos.UpdateSkiResortSettingsRequest;
import org.mapstruct.Mapper;

/**
 * Interfaccia da cui MapStruct genera un bean Spring. Le viste contengono già i DTO geografici.
 */
@Mapper(componentModel = "spring")
public interface SkiMapper {
    SkiResortResponse toResponse(SkiResortView view);
    SkiPassAvailabilityResponse toResponse(SkiPassAvailabilityView view);
    SkiPassResponse toResponse(SkiPassView view);
    SkiPassCommand toCommand(BookSkiPassRequest request);
    SkiResortSettings toCommand(UpdateSkiResortSettingsRequest request);
}
