package com.monitoring.webui.client;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.client.OAuth2AuthorizeRequest;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClient;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientManager;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.OAuth2AccessToken;
import org.springframework.security.oauth2.core.user.DefaultOAuth2User;
import org.springframework.security.oauth2.core.user.OAuth2User;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AccessTokenProviderTest {

    private OAuth2AuthorizedClientManager manager;
    private AccessTokenProvider provider;

    @BeforeEach
    void setUp() {
        manager = mock(OAuth2AuthorizedClientManager.class);
        provider = new AccessTokenProvider(manager);
    }

    @AfterEach
    void clearSecurityContext() {
        // SecurityContextHolder хранит состояние в потоке: без очистки оно протекло бы в соседние тесты
        SecurityContextHolder.clearContext();
    }

    @Test
    void returnsAccessTokenOfCurrentUser() {
        OAuth2AuthenticationToken authentication = loginAs("keycloak");
        when(manager.authorize(any(OAuth2AuthorizeRequest.class))).thenReturn(authorizedClient("access-123"));

        assertThat(provider.currentAccessToken()).isEqualTo("access-123");

        ArgumentCaptor<OAuth2AuthorizeRequest> request = ArgumentCaptor.forClass(OAuth2AuthorizeRequest.class);
        verify(manager).authorize(request.capture());
        // токен запрашивается для той же регистрации клиента, через которую пользователь вошёл
        assertThat(request.getValue().getClientRegistrationId()).isEqualTo("keycloak");
        assertThat(request.getValue().getPrincipal()).isSameAs(authentication);
    }

    @Test
    void failsClearlyWhenThereIsNoOAuthLogin() {
        assertThatThrownBy(() -> provider.currentAccessToken())
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("Нет аутентифицированного пользователя");
    }

    @Test
    void failsClearlyForNonOAuthAuthentication() {
        SecurityContextHolder.getContext().setAuthentication(
            UsernamePasswordAuthenticationToken.authenticated("user", "n/a", List.of()));

        assertThatThrownBy(() -> provider.currentAccessToken())
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("Нет аутентифицированного пользователя");
    }

    @Test
    void failsClearlyWhenAuthorizedClientCannotBeObtained() {
        loginAs("keycloak");
        when(manager.authorize(any(OAuth2AuthorizeRequest.class))).thenReturn(null);

        assertThatThrownBy(() -> provider.currentAccessToken())
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("Не удалось получить access token");
    }

    private OAuth2AuthenticationToken loginAs(String registrationId) {
        OAuth2User user = new DefaultOAuth2User(
            List.of(new SimpleGrantedAuthority("ROLE_USER")), Map.of("sub", "user-1"), "sub");
        OAuth2AuthenticationToken authentication =
            new OAuth2AuthenticationToken(user, user.getAuthorities(), registrationId);
        SecurityContextHolder.getContext().setAuthentication(authentication);
        return authentication;
    }

    private OAuth2AuthorizedClient authorizedClient(String tokenValue) {
        ClientRegistration registration = ClientRegistration.withRegistrationId("keycloak")
            .clientId("web-ui-client")
            .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
            .redirectUri("http://localhost/callback")
            .authorizationUri("http://keycloak.test/auth")
            .tokenUri("http://keycloak.test/token")
            .build();
        OAuth2AccessToken token = new OAuth2AccessToken(
            OAuth2AccessToken.TokenType.BEARER, tokenValue, Instant.now(), Instant.now().plusSeconds(300));
        return new OAuth2AuthorizedClient(registration, "user-1", token);
    }
}
