package com.springverse.common.security;

import org.junit.jupiter.api.Test;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class KeycloakJwtTest {

    @Test
    void realmRolesBecomeRoleAuthoritiesAndTheUsernameBecomesTheName() {
        Jwt jwt = token(Map.of("realm_access", Map.of("roles", List.of("customer", "offline_access"))));

        var authentication = KeycloakJwt.authenticationConverter().convert(jwt);

        assertThat(authentication.getName()).isEqualTo("alice");
        // Spring Security 7 also adds FACTOR_BEARER, recording how the user authenticated (for multi-factor rules).
        assertThat(authentication.getAuthorities()).extracting(GrantedAuthority::getAuthority)
                .contains("ROLE_customer", "ROLE_offline_access")
                .allMatch(authority -> authority.startsWith("ROLE_") || authority.startsWith("FACTOR_"));
    }

    @Test
    void aTokenWithoutRealmRolesHasNoAuthorities() {
        assertThat(new KeycloakJwt.RealmRolesConverter().convert(token(Map.of()))).isEmpty();
    }

    private static Jwt token(Map<String, Object> extraClaims) {
        var builder = Jwt.withTokenValue("token")
                .header("alg", "RS256")
                .subject("4f1c2a8e-0000-0000-0000-000000000000")
                .claim(KeycloakJwt.USERNAME_CLAIM, "alice")
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(300));
        extraClaims.forEach(builder::claim);
        return builder.build();
    }
}
