package com.monitoring.apigateway.filter;

import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.Ordered;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

import java.time.Duration;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Logs metadata for successful and rejected requests; never logs credentials or payloads. */
@Component
public class LoggingFilter implements WebFilter, Ordered {

    private static final Logger log = LoggerFactory.getLogger(LoggingFilter.class);
    private static final Pattern TRACEPARENT = Pattern.compile("^[0-9a-fA-F]{2}-([0-9a-fA-F]{32})-[0-9a-fA-F]{16}-[0-9a-fA-F]{2}$");
    private final ObjectProvider<Tracer> tracerProvider;

    public LoggingFilter(ObjectProvider<Tracer> tracerProvider) {
        this.tracerProvider = tracerProvider;
    }

    @Override
    public int getOrder() {
        // Runs after CorrelationIdFilter but still wraps Spring Security's 401/403 responses.
        return Ordered.HIGHEST_PRECEDENCE + 10;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        ServerHttpRequest request = exchange.getRequest();
        long started = System.nanoTime();
        String correlationId = exchange.getAttributeOrDefault(
            CorrelationIdFilter.EXCHANGE_ATTRIBUTE,
            request.getHeaders().getFirst(CorrelationIdFilter.HEADER_NAME));

        return chain.filter(exchange).doFinally(signal -> {
            long durationMs = Duration.ofNanos(System.nanoTime() - started).toMillis();
            String traceId = resolveTraceId(request);
            // MDC is scoped to this synchronous log call and always cleared; the identifier itself
            // is propagated through the reactive exchange/Reactor Context, not ThreadLocal.
            try (MDC.MDCCloseable ignored = MDC.putCloseable("correlationId", correlationId)) {
                log.info("http_request method={} path={} status={} durationMs={} correlationId={} traceId={}",
                    request.getMethod(), request.getURI().getRawPath(),
                    exchange.getResponse().getStatusCode(), durationMs, correlationId, traceId);
            }
        });
    }

    private String resolveTraceId(ServerHttpRequest request) {
        Tracer tracer = tracerProvider.getIfAvailable();
        if (tracer != null) {
            Span span = tracer.currentSpan();
            if (span != null && span.context() != null) return span.context().traceId();
        }
        String traceparent = request.getHeaders().getFirst("traceparent");
        if (traceparent == null) return "-";
        Matcher matcher = TRACEPARENT.matcher(traceparent);
        return matcher.matches() ? matcher.group(1) : "-";
    }
}
