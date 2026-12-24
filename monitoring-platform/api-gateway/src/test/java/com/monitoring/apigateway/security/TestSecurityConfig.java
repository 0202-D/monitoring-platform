package com.monitoring.apigateway.security;

import com.monitoring.apigateway.testutil.TestJwtUtil;
import com.monitoring.apigateway.testutil.TestJwksServer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusReactiveJwtDecoder;
import org.springframework.security.oauth2.jwt.ReactiveJwtDecoder;

/** Uses a local RSA JWKS endpoint and test issuer; no real Keycloak credentials or network. */
@Configuration
public class TestSecurityConfig {

    @Bean
    @Primary
    ReactiveJwtDecoder testJwtDecoder() {
        NimbusReactiveJwtDecoder decoder = NimbusReactiveJwtDecoder.withJwkSetUri(TestJwksServer.uri()).build();
        OAuth2TokenValidator<Jwt> validator = JwtValidators.createDefaultWithIssuer(TestJwtUtil.TEST_ISSUER);
        decoder.setJwtValidator(validator);
        return decoder;
    }
}
