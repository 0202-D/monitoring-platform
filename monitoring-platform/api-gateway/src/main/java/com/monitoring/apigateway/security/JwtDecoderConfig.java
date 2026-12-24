package com.monitoring.apigateway.security;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusReactiveJwtDecoder;
import org.springframework.security.oauth2.jwt.ReactiveJwtDecoder;
import org.springframework.security.oauth2.jwt.ReactiveJwtDecoders;

/**
 * Uses standard OIDC issuer discovery by default. When the issuer hostname is browser-facing
 * and not reachable from the Gateway container, KEYCLOAK_JWKS_URI can point to the internal
 * Keycloak service while issuer validation continues to use the exact external issuer.
 */
@Configuration
public class JwtDecoderConfig {

    @Bean
    @ConditionalOnMissingBean(ReactiveJwtDecoder.class)
    @ConditionalOnProperty(name = "gateway.security.jwt-decoder.enabled", havingValue = "true", matchIfMissing = true)
    ReactiveJwtDecoder jwtDecoder(
        @Value("${keycloak.issuer-uri:http://localhost:8180/realms/monitoring-platform}") String issuer,
        @Value("${keycloak.jwks-uri:}") String jwksUri
    ) {
        if (issuer == null || issuer.isBlank()) {
            throw new IllegalStateException("KEYCLOAK_ISSUER_URI must not be blank");
        }

        if (jwksUri == null || jwksUri.isBlank()) {
            // OIDC discovery (.well-known/openid-configuration) resolves the JWKS endpoint.
            return ReactiveJwtDecoders.fromIssuerLocation(issuer);
        }

        // Explicit internal JWKS URL avoids attempting to contact an external issuer hostname
        // from inside Docker/Kubernetes. The token's iss claim is still validated against issuer.
        NimbusReactiveJwtDecoder decoder = NimbusReactiveJwtDecoder.withJwkSetUri(jwksUri).build();
        OAuth2TokenValidator<Jwt> validator = JwtValidators.createDefaultWithIssuer(issuer);
        decoder.setJwtValidator(validator);
        return decoder;
    }
}
