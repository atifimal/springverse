package com.springverse.common.security;

import org.springframework.core.convert.converter.Converter;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;

import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * Maps a Keycloak access token to Spring Security.
 *
 * <p>Keycloak puts realm roles in a nested claim:
 * <pre>
 *   { "preferred_username": "alice", "realm_access": { "roles": ["customer", "offline_access"] }, ... }
 * </pre>
 * Spring's default converter only reads the flat {@code scope} claim, so roles become authorities here:
 * {@code customer} → {@code ROLE_customer}, which is what {@code hasRole("customer")} checks. The user name
 * (the authentication's {@code getName()}) is taken from {@code preferred_username} instead of the opaque
 * {@code sub} UUID.
 *
 * <p>Used by both the reactive gateway (wrapped in {@code ReactiveJwtAuthenticationConverterAdapter}) and the
 * servlet services.
 */
public final class KeycloakJwt {

    public static final String USERNAME_CLAIM = "preferred_username";

    private KeycloakJwt() {
    }

    public static JwtAuthenticationConverter authenticationConverter() {
        var converter = new JwtAuthenticationConverter();
        converter.setJwtGrantedAuthoritiesConverter(new RealmRolesConverter());
        converter.setPrincipalClaimName(USERNAME_CLAIM);
        return converter;
    }

    /** Realm roles from {@code realm_access.roles}, as {@code ROLE_*} authorities. */
    public static final class RealmRolesConverter implements Converter<Jwt, Collection<GrantedAuthority>> {

        @Override
        public Collection<GrantedAuthority> convert(Jwt jwt) {
            Map<String, Object> realmAccess = jwt.getClaimAsMap("realm_access");
            if (realmAccess == null || !(realmAccess.get("roles") instanceof Collection<?> roles)) {
                return List.of();
            }
            return roles.stream()
                    .map(role -> (GrantedAuthority) new SimpleGrantedAuthority("ROLE_" + role))
                    .toList();
        }
    }
}
