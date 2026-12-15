// Il token del worker: rotte spente senza token, avvio fermo con un token corto.
package it.unical.geosentinel.weather.infrastructure.security;

import it.unical.geosentinel.shared.web.ProblemDetailWriter;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ServiceTokenFilterTest {
    private final ProblemDetailWriter writer = new ProblemDetailWriter(JsonMapper.builder().build());

    @Test
    void withoutATokenTheRoutesDoNotExist() throws Exception {
        var filter = new InternalApiSecurityConfig.ServiceTokenFilter("", writer);
        var request = new MockHttpServletRequest("GET", "/api/v1/internal/weather/targets");
        request.addHeader(InternalApiSecurityConfig.HEADER, "");
        var response = new MockHttpServletResponse();
        filter.doFilter(request, response, new MockFilterChain());
        assertThat(response.getStatus()).isEqualTo(404);
    }

    @Test
    void aShortTokenStopsTheStartup() {
        assertThatThrownBy(() -> new InternalApiSecurityConfig.ServiceTokenFilter("short", writer))
                .isInstanceOf(IllegalStateException.class);
    }
}
