package com.springverse.order.config.security;

import com.springverse.common.security.KeycloakJwt;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;

/**
 * order-service checks the access token itself, even though the gateway already did (defence in depth): a
 * request that reaches the service some other way, from inside the network or through a misconfigured route,
 * still needs a valid token. The same token is forwarded by the gateway, so no extra login is involved.
 *
 * <p>URL rules here are coarse; whether a user may see a particular order is decided in {@code OrderController}.
 */
@Configuration(proxyBeanMethods = false)
public class SecurityConfig {

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        return http
                .csrf(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(requests -> requests
                        // Prometheus scrapes without a token (see the gateway's SecurityConfig for production).
                        .requestMatchers("/actuator/health/**", "/actuator/info", "/actuator/prometheus").permitAll()
                        .requestMatchers("/api/audit/**").hasRole("admin")
                        .anyRequest().authenticated())
                .oauth2ResourceServer(oauth2 -> oauth2.jwt(jwt -> jwt.jwtAuthenticationConverter(KeycloakJwt.authenticationConverter())))
                .build();
    }
}
