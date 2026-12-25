package com.infralio.platform.identity;

import com.infralio.platform.common.InfralioProperties;
import com.infralio.platform.common.RateLimitFilter;
import jakarta.servlet.http.HttpServletResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.www.BasicAuthenticationFilter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

@Configuration
public class SecurityConfig {

    @Bean
    PasswordEncoder passwordEncoder() { return new BCryptPasswordEncoder(12); }

    @Bean
    JwtDecoder jwtDecoder(JwtService jwt) { return jwt.decoder(); }

    /**
     * Prometheus scrape endpoint: closed unless INFRALIO_METRICS_TOKEN is set, then requires
     * "Authorization: Bearer <token>" (constant-time compare). Not reachable with user JWTs or API keys.
     */
    @Bean
    @Order(0)
    SecurityFilterChain metrics(HttpSecurity http, @Value("${infralio.metrics-token:}") String token) throws Exception {
        byte[] expected = token.getBytes(StandardCharsets.UTF_8);
        OncePerRequestFilter gate = new OncePerRequestFilter() {
            @Override
            protected void doFilterInternal(jakarta.servlet.http.HttpServletRequest req, HttpServletResponse res, jakarta.servlet.FilterChain chain)
                    throws java.io.IOException, jakarta.servlet.ServletException {
                String h = req.getHeader("Authorization");
                boolean ok = expected.length >= 16 && h != null && h.startsWith("Bearer ")
                        && MessageDigest.isEqual(h.substring(7).getBytes(StandardCharsets.UTF_8), expected);
                if (!ok) { res.sendError(HttpServletResponse.SC_NOT_FOUND); return; }
                chain.doFilter(req, res);
            }
        };
        http.securityMatcher("/actuator/prometheus")
            .csrf(AbstractHttpConfigurer::disable)
            .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .authorizeHttpRequests(a -> a.anyRequest().permitAll())
            .addFilterBefore(gate, BasicAuthenticationFilter.class);
        return http.build();
    }

    /** Data plane: authenticated by ApiKeyAuthFilter (servlet filter); no JWT/bearer parsing here. */
    @Bean
    @Order(1)
    SecurityFilterChain dataPlane(HttpSecurity http) throws Exception {
        http.securityMatcher("/data/**", "/mcp")
            .csrf(AbstractHttpConfigurer::disable)
            .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .headers(h -> h.frameOptions(f -> f.deny()))
            .authorizeHttpRequests(a -> a.anyRequest().permitAll());
        return http.build();
    }

    @Bean
    @Order(2)
    SecurityFilterChain api(HttpSecurity http, RateLimitFilter rateLimit) throws Exception {
        http
            // Stateless bearer-token API: no cookies are used for auth, so CSRF does not apply.
            .csrf(AbstractHttpConfigurer::disable)
            .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .cors(Customizer.withDefaults())
            .headers(h -> h.contentTypeOptions(Customizer.withDefaults())
                    .frameOptions(f -> f.deny())
                    .httpStrictTransportSecurity(Customizer.withDefaults()))
            .authorizeHttpRequests(a -> a
                    .requestMatchers("/api/v1/auth/**", "/public/**", "/ws/**").permitAll()
                    .requestMatchers("/actuator/health/**", "/actuator/info").permitAll()
                    .requestMatchers("/v3/api-docs/**", "/swagger-ui/**", "/swagger-ui.html").permitAll()
                    .requestMatchers(HttpMethod.OPTIONS, "/**").permitAll()
                    .anyRequest().authenticated())
            .oauth2ResourceServer(o -> o.jwt(Customizer.withDefaults()))
            .addFilterBefore(rateLimit, BasicAuthenticationFilter.class);
        return http.build();
    }

    @Bean
    CorsConfigurationSource corsConfigurationSource(InfralioProperties props) {
        CorsConfiguration c = new CorsConfiguration();
        c.setAllowedOrigins(props.cors().allowedOrigins());
        c.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
        c.setAllowedHeaders(List.of("Authorization", "Content-Type"));
        c.setMaxAge(3600L);
        UrlBasedCorsConfigurationSource s = new UrlBasedCorsConfigurationSource();
        s.registerCorsConfiguration("/**", c);
        return s;
    }
}
