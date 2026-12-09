// Mapper MapStruct della feature dei funghi: richieste REST verso i comandi, viste del service verso le risposte.
package it.unical.geosentinel.mushroom.web.dto;

import it.unical.geosentinel.mushroom.application.dto.MushroomViews.CreateSpotCommand;
import it.unical.geosentinel.mushroom.application.dto.MushroomViews.CurrentModelView;
import it.unical.geosentinel.mushroom.application.dto.MushroomViews.ModelSummaryView;
import it.unical.geosentinel.mushroom.application.dto.MushroomViews.SpeciesView;
import it.unical.geosentinel.mushroom.application.dto.MushroomViews.SpotView;
import it.unical.geosentinel.mushroom.web.dto.MushroomDtos.CreateSpotRequest;
import it.unical.geosentinel.mushroom.web.dto.MushroomDtos.CurrentModelResponse;
import it.unical.geosentinel.mushroom.web.dto.MushroomDtos.ModelSummaryResponse;
import it.unical.geosentinel.mushroom.web.dto.MushroomDtos.SpeciesResponse;
import it.unical.geosentinel.mushroom.web.dto.MushroomDtos.SpotResponse;
import it.unical.geosentinel.shared.web.geo.GeometryMapper;
import org.mapstruct.Mapper;

import java.util.UUID;

/**
 * Interfaccia da cui MapStruct genera un bean Spring; la posizione passa da {@link GeometryMapper}.
 */
@Mapper(componentModel = "spring", uses = GeometryMapper.class)
public interface MushroomMapper {
    SpeciesResponse toResponse(SpeciesView view);
    SpotResponse toResponse(SpotView view, UUID coverMediaId, String coverUrl);
    CreateSpotCommand toCommand(CreateSpotRequest request);
    ModelSummaryResponse toResponse(ModelSummaryView view);
    CurrentModelResponse toResponse(CurrentModelView view);
}
