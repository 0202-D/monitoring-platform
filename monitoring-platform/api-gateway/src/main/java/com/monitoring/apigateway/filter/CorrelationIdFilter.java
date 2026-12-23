package com.monitoring.apigateway.filter;

import org.springframework.core.Ordered;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

import java.util.UUID;
import java.util.regex.Pattern;

/** Adds a validated correlation identifier before Spring Security and Gateway routing. */
@Component
public class CorrelationIdFilter implements WebFilter, Ordered {

    public static final String HEADER_NAME = "X-Correlation-ID";
    public static final String EXCHANGE_ATTRIBUTE = CorrelationIdFilter.class.getName() + ".correlationId";
    private static final int MAX_LENGTH = 128;
    private static final Pattern VALID_VALUE = Pattern.compile("[A-Za-z0-9._-]{1,128}");

    @Override
    public int getOrder() {
        // Before Spring Security so 401/403 responses also carry the correlation identifier.
        return Ordered.HIGHEST_PRECEDENCE + 5;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        String correlationId = validatedOrGenerated(exchange.getRequest().getHeaders().getFirst(HEADER_NAME));
        ServerHttpRequest request = exchange.getRequest().mutate()
            .headers(headers -> headers.set(HEADER_NAME, correlationId))
            .build();
        ServerWebExchange mutated = exchange.mutate().request(request).build();
        mutated.getAttributes().put(EXCHANGE_ATTRIBUTE, correlationId);
        mutated.getResponse().getHeaders().set(HEADER_NAME, correlationId);
        mutated.getResponse().beforeCommit(() -> {
            mutated.getResponse().getHeaders().set(HEADER_NAME, correlationId);
            return Mono.empty();
        });

        return chain.filter(mutated)
            .contextWrite(context -> context.put("correlationId", correlationId));
    }

    static String validatedOrGenerated(String candidate) {
        if (candidate == null || candidate.length() > MAX_LENGTH || !VALID_VALUE.matcher(candidate).matches()) {
            return UUID.randomUUID().toString();
        }
        return candidate;
    }
}
