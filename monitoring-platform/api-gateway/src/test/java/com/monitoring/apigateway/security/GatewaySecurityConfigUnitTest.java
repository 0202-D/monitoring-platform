package com.monitoring.apigateway.security;

import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;

import java.lang.reflect.Method;
import java.util.Collection;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Unit-тест извлечения ролей из claim realm_access.roles Keycloak.
 */
class GatewaySecurityConfigUnitTest {

    @Test
    void extractRealmRolesMapsKeycloakRolesToSpringAuthorities() throws Exception {
        GatewaySecurityConfig config = new GatewaySecurityConfig();
        Method method = GatewaySecurityConfig.class.getDeclaredMethod("extractRealmRoles", Jwt.class);
        method.setAccessible(true);

        Jwt jwt = Mockito.mock(Jwt.class);
        Mockito.when(jwt.getClaim("realm_access"))
            .thenReturn(Map.of("roles", List.of("user", "admin")));

        Collection<GrantedAuthority> authorities = (Collection<GrantedAuthority>) method.invoke(config, jwt);
        assertThat(authorities).containsExactlyInAnyOrder(
            new SimpleGrantedAuthority("ROLE_USER"),
            new SimpleGrantedAuthority("ROLE_ADMIN")
        );
    }

    @Test
    void extractRealmRolesReturnsEmptyWhenNoRealmAccess() throws Exception {
        GatewaySecurityConfig config = new GatewaySecurityConfig();
        Method method = GatewaySecurityConfig.class.getDeclaredMethod("extractRealmRoles", Jwt.class);
        method.setAccessible(true);

        Jwt jwt = Mockito.mock(Jwt.class);
        Mockito.when(jwt.getClaim("realm_access")).thenReturn(null);

        assertThat((Collection<GrantedAuthority>) method.invoke(config, jwt)).isEmpty();
    }

    @Test
    void extractRealmRolesReturnsEmptyWhenNoRoles() throws Exception {
        GatewaySecurityConfig config = new GatewaySecurityConfig();
        Method method = GatewaySecurityConfig.class.getDeclaredMethod("extractRealmRoles", Jwt.class);
        method.setAccessible(true);

        Jwt jwt = Mockito.mock(Jwt.class);
        Mockito.when(jwt.getClaim("realm_access")).thenReturn(Map.of());

        assertThat((Collection<GrantedAuthority>) method.invoke(config, jwt)).isEmpty();
    }
}
