package com.springverse.order.config.security;

import com.springverse.common.security.KeycloakJwt;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.jwt.Jwt;

/**
 * The caller, as far as order-service cares: a user name and whether they are an admin.
 *
 * @param username Keycloak's {@code preferred_username}; used as the customer id of their orders
 */
public record CurrentUser(String username, boolean admin) {

    public static CurrentUser from(Authentication authentication) {
        String username = authentication.getPrincipal() instanceof Jwt jwt && jwt.hasClaim(KeycloakJwt.USERNAME_CLAIM)
                ? jwt.getClaimAsString(KeycloakJwt.USERNAME_CLAIM)
                : authentication.getName();
        boolean admin = authentication.getAuthorities().stream()
                .anyMatch(authority -> "ROLE_admin".equals(authority.getAuthority()));
        return new CurrentUser(username, admin);
    }

    /** Admins may act on any customer's orders, everyone else only on their own. */
    public boolean mayAccess(String customerId) {
        return admin || username.equals(customerId);
    }
}
