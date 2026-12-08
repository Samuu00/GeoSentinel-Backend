// Test del controller dei posti sulla corsa con il cambio di visibilità: le chiavi delle foto si leggono in una
// transazione diversa da quella che controlla il posto, quindi la visibilità si ricontrolla dopo.
package it.unical.geosentinel.mushroom;

import it.unical.geosentinel.identity.application.UserQueryService;
import it.unical.geosentinel.identity.infrastructure.security.CurrentUser;
import it.unical.geosentinel.media.application.MediaService;
import it.unical.geosentinel.media.application.dto.MediaCommands.PhotoLink;
import it.unical.geosentinel.media.application.dto.MediaCommands.PostView;
import it.unical.geosentinel.media.domain.MediaTargetType;
import it.unical.geosentinel.mushroom.application.MushroomSpotService;
import it.unical.geosentinel.mushroom.application.dto.MushroomViews.SpotView;
import it.unical.geosentinel.mushroom.domain.SpotVisibility;
import it.unical.geosentinel.mushroom.web.MushroomSpotController;
import it.unical.geosentinel.mushroom.web.dto.MushroomMapper;
import it.unical.geosentinel.shared.domain.exception.ResourceNotFoundException;
import it.unical.geosentinel.shared.web.geo.GeoPointDto;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anySet;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MushroomSpotControllerTest {
    private static final UUID ME = UUID.randomUUID();
    private static final UUID SPOT = UUID.randomUUID();
    private static final Pageable PAGE = PageRequest.of(0, 20, Sort.by(Sort.Direction.DESC, "createdAt"));

    private final MushroomSpotService spots = mock(MushroomSpotService.class);
    private final MediaService media = mock(MediaService.class);
    private final MushroomMapper mapper = mock(MushroomMapper.class);
    private final CurrentUser currentUser = mock(CurrentUser.class);
    private final MushroomSpotController controller =
            new MushroomSpotController(spots, mapper, currentUser, media, mock(UserQueryService.class));

    @BeforeEach
    void setUp() {
        when(currentUser.getRequiredUserId()).thenReturn(ME);
    }

    private static SpotView publicSpotOfAnother() {
        return new SpotView(SPOT, new GeoPointDto(39.3, 16.3), null, LocalDate.of(2026, 12, 7), null,
                SpotVisibility.PUBLIC, false, false, Instant.EPOCH);
    }

    /** Il posto diventa privato dopo il primo controllo: chi non è il proprietario riceve 404, non gli URL. */
    @Test
    void postsOfASpotMadePrivateMeanwhileAreNotReturned() {
        when(spots.get(ME, SPOT)).thenReturn(publicSpotOfAnother()).thenThrow(new ResourceNotFoundException("MushroomSpot", SPOT));
        when(media.postsOf(eq(MediaTargetType.MUSHROOM_SPOT), eq(SPOT), isNull(), any()))
                .thenReturn(new PageImpl<>(List.of(new PostView(UUID.randomUUID(), UUID.randomUUID(), Instant.EPOCH, "https://signed"))));

        assertThatThrownBy(() -> controller.posts(SPOT, PAGE)).isInstanceOf(ResourceNotFoundException.class);
    }

    /** Copertina di un posto reso privato mentre si leggeva: il posto resta nella lista, la copertina no. */
    @Test
    void coverOfASpotMadePrivateMeanwhileIsDropped() {
        when(spots.get(ME, SPOT)).thenReturn(publicSpotOfAnother());
        when(media.coversOf(eq(MediaTargetType.MUSHROOM_SPOT), anyCollection(), anySet(), eq(ME)))
                .thenReturn(Map.of(SPOT, new PhotoLink(UUID.randomUUID(), "https://signed")));
        when(spots.visibleIdsOf(eq(ME), anyCollection())).thenReturn(Set.of());

        controller.get(SPOT);

        verify(mapper).toResponse(any(SpotView.class), isNull(), isNull());
    }
}
