// Catena di sicurezza separata per /api/v1/internal/**: niente JWT né rate limit, solo il token di servizio del
// worker nell'header X-Service-Token. Viene prima della catena principale, che copre tutte le altre richieste.
package it.unical.geosentinel.weather.infrastructure.security;

import it.unical.geosentinel.shared.web.ProblemDetailWriter;
import it.unical.geosentinel.shared.web.ProblemTypes;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.AnonymousAuthenticationFilter;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/**
 * Le rotte interne esistono solo se {@code geosentinel.weather.service-token} è configurato: senza, rispondono 404.
 */
@Configuration
public class InternalApiSecurityConfig {
    /** Header con il token del worker. */
    public static final String HEADER = "X-Service-Token";

    /**
     * @param http   builder di Spring Security
     * @param token  {@code WEATHER_SERVICE_TOKEN}, vuoto se le rotte interne sono spente
     * @param writer scrittore degli errori RFC 7807
     * @return la catena delle rotte interne
     * @throws Exception se la configurazione non è valida
     */
    @Bean
    @Order(1)
    public SecurityFilterChain internalFilterChain(HttpSecurity http,
                                                   @Value("${geosentinel.weather.service-token:}") String token,
                                                   ProblemDetailWriter writer) throws Exception {
        http.securityMatcher("/api/v1/internal/**")
                .csrf(AbstractHttpConfigurer::disable)
                .sessionManagement(sm -> sm.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .addFilterBefore(new ServiceTokenFilter(token, writer), AnonymousAuthenticationFilter.class)
                .authorizeHttpRequests(auth -> auth.anyRequest().permitAll());
        return http.build();
    }

    /**
     * Controlla il token a tempo costante. Non è un {@code @Component}: Spring Boot lo registrerebbe anche come
     * filtro servlet su tutte le richieste.
     */
    static final class ServiceTokenFilter extends OncePerRequestFilter {
        private final byte[] expected;
        private final ProblemDetailWriter writer;

        ServiceTokenFilter(String token, ProblemDetailWriter writer) {
            if (!token.isBlank() && token.length() < 32) {
                throw new IllegalStateException("WEATHER_SERVICE_TOKEN must be at least 32 characters");
            }
            this.expected = token.isBlank() ? null : token.getBytes(StandardCharsets.UTF_8);
            this.writer = writer;
        }

        @Override
        protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
                throws ServletException, IOException {
            if (expected == null) {
                ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, "Resource not found");
                problem.setType(ProblemTypes.NOT_FOUND);
                writer.write(response, problem);
                return;
            }
            String sent = request.getHeader(HEADER);
            if (sent == null || !MessageDigest.isEqual(expected, sent.getBytes(StandardCharsets.UTF_8))) {
                ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.UNAUTHORIZED, "Invalid service token");
                problem.setType(ProblemTypes.UNAUTHORIZED);
                writer.write(response, problem);
                return;
            }
            chain.doFilter(request, response);
        }
    }
}
