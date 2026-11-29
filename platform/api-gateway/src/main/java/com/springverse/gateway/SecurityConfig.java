package com.springverse.gateway;

import com.springverse.common.security.KeycloakJwt;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.web.server.ServerHttpSecurity;
import org.springframework.security.oauth2.server.resource.authentication.ReactiveJwtAuthenticationConverterAdapter;
import org.springframework.security.web.server.SecurityWebFilterChain;

/**
 * The gateway is an OAuth2 <b>resource server</b>: every request must carry a Keycloak access token
 * ({@code Authorization: Bearer ...}), except the public catalogue. The gateway checks the token's signature
 * against Keycloak's public keys (fetched once from the issuer), its expiry and its issuer. No session, no
 * cookies, no call to Keycloak per request.
 *
 * <p>The token is passed on to the services unchanged, so order-service can check it again and know who the
 * user is (defence in depth: the gateway is not the only line of protection).
 *
 * <p>Coarse rules live here, per URL and role. Rules that need data ("is this your order?") live in the service.
 * The first matching rule wins, so specific paths come before general ones.
 */
@Configuration(proxyBeanMethods = false)
public class SecurityConfig {

    @Bean
    public SecurityWebFilterChain securityWebFilterChain(ServerHttpSecurity http) {
        return http
                // Stateless API with bearer tokens: no cookies, so no CSRF risk.
                .csrf(ServerHttpSecurity.CsrfSpec::disable)
                .authorizeExchange(exchange -> exchange
                        // Prometheus scrapes without a token. In production, put actuator on its own port
                        // (management.server.port) that only the monitoring network can reach.
                        .pathMatchers("/actuator/health/**", "/actuator/info", "/actuator/prometheus").permitAll()
                        .pathMatchers(HttpMethod.POST, "/api/products/*/reserve").hasAnyRole("customer", "admin")
                        .pathMatchers(HttpMethod.GET, "/api/products/**").permitAll()
                        .pathMatchers("/api/products/**").hasRole("admin")
                        .pathMatchers("/api/analytics/**", "/api/audit/**").hasRole("admin")
                        .anyExchange().authenticated())
                .oauth2ResourceServer(oauth2 -> oauth2.jwt(jwt -> jwt.jwtAuthenticationConverter(
                        new ReactiveJwtAuthenticationConverterAdapter(KeycloakJwt.authenticationConverter()))))
                .build();
    }
}
