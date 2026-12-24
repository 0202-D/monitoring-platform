package com.monitoring.apigateway.filter;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.ReactiveSecurityContextHolder;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.net.InetSocketAddress;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/**
 * In-memory token-bucket limiter. Limits are per Gateway instance, not cluster-wide.
 * Authenticated users are identified only from Spring Security's verified context;
 * unverified JWT payloads and caller-supplied identity headers are never trusted.
 */
@Component
public class RateLimitFilter implements GlobalFilter, Ordered {

    private static final int MAX_BUCKETS = 10_000;
    private static final long IDLE_TTL_NANOS = TimeUnit.MINUTES.toNanos(10);

    private final boolean enabled;
    private final double requestsPerSecond;
    private final int burstCapacity;
    private final ConcurrentHashMap<String, Bucket> buckets = new ConcurrentHashMap<>();
    private final Bucket overflowBucket;
    private volatile long lastCleanupNanos;

    public RateLimitFilter(
        @Value("${gateway.rate-limit.enabled:true}") boolean enabled,
        @Value("${gateway.rate-limit.requests-per-second:10}") double requestsPerSecond,
        @Value("${gateway.rate-limit.burst-capacity:20}") int burstCapacity
    ) {
        if (!Double.isFinite(requestsPerSecond) || requestsPerSecond <= 0 || burstCapacity < 1) {
            throw new IllegalArgumentException("Rate-limit rate and burst capacity must be positive");
        }
        this.enabled = enabled;
        this.requestsPerSecond = requestsPerSecond;
        this.burstCapacity = burstCapacity;
        this.overflowBucket = new Bucket(requestsPerSecond, burstCapacity);
    }

    @Override
    public int getOrder() {
        // Runs after Spring Security has populated ReactiveSecurityContextHolder.
        return Ordered.LOWEST_PRECEDENCE - 100;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        if (!enabled || isExempt(exchange)) {
            return chain.filter(exchange);
        }

        return ReactiveSecurityContextHolder.getContext()
            .map(SecurityContext::getAuthentication)
            .filter(this::isAuthenticatedUser)
            .map(authentication -> "user:" + safePrincipal(authentication.getName()))
            .defaultIfEmpty(clientIpKey(exchange))
            .flatMap(key -> {
                Bucket bucket = bucketFor(key);
                if (bucket.tryConsume()) {
                    return chain.filter(exchange);
                }
                exchange.getResponse().setStatusCode(HttpStatus.TOO_MANY_REQUESTS);
                long retryAfter = Math.max(1L, (long) Math.ceil(1.0 / requestsPerSecond));
                exchange.getResponse().getHeaders().set("Retry-After", Long.toString(retryAfter));
                return exchange.getResponse().setComplete();
            });
    }

    private boolean isExempt(ServerWebExchange exchange) {
        String path = exchange.getRequest().getURI().getPath();

        return HttpMethod.OPTIONS.equals(exchange.getRequest().getMethod())
                || path.startsWith("/actuator/")
                || !(path.equals("/api") || path.startsWith("/api/"));
    }

    private boolean isAuthenticatedUser(Authentication authentication) {
        return authentication != null && authentication.isAuthenticated()
            && !(authentication instanceof AnonymousAuthenticationToken)
            && authentication.getName() != null && !authentication.getName().isBlank();
    }

    private String safePrincipal(String name) {
        // Bound key length and prevent arbitrary identity values from inflating memory use.
        return name.length() <= 128 ? name : Integer.toHexString(name.hashCode());
    }

    private String clientIpKey(ServerWebExchange exchange) {
        InetSocketAddress remote = exchange.getRequest().getRemoteAddress();
        String address = remote == null ? "unknown" : remote.getAddress() != null
            ? remote.getAddress().getHostAddress() : remote.getHostString();
        return "ip:" + address;
    }

    private Bucket bucketFor(String key) {
        Bucket existing = buckets.get(key);
        if (existing != null) return existing;
        if (buckets.size() >= MAX_BUCKETS) cleanupIdleBuckets();
        if (buckets.size() >= MAX_BUCKETS) return overflowBucket;
        return buckets.computeIfAbsent(key, ignored -> new Bucket(requestsPerSecond, burstCapacity));
    }

    private void cleanupIdleBuckets() {
        long now = System.nanoTime();
        if (now - lastCleanupNanos < TimeUnit.SECONDS.toNanos(30)) return;
        synchronized (this) {
            if (now - lastCleanupNanos < TimeUnit.SECONDS.toNanos(30)) return;
            buckets.entrySet().removeIf(entry -> now - entry.getValue().lastAccessNanos() > IDLE_TTL_NANOS);
            lastCleanupNanos = now;
        }
    }

    static final class Bucket {
        private final double refillPerSecond;
        private final int capacity;
        private double tokens;
        private long lastRefillNanos;
        private long lastAccessNanos;

        Bucket(double refillPerSecond, int capacity) {
            this.refillPerSecond = refillPerSecond;
            this.capacity = capacity;
            this.tokens = capacity;
            this.lastRefillNanos = System.nanoTime();
            this.lastAccessNanos = lastRefillNanos;
        }

        synchronized boolean tryConsume() {
            long now = System.nanoTime();
            double elapsedSeconds = (now - lastRefillNanos) / 1_000_000_000.0;
            tokens = Math.min(capacity, tokens + elapsedSeconds * refillPerSecond);
            lastRefillNanos = now;
            lastAccessNanos = now;
            if (tokens < 1.0) return false;
            tokens -= 1.0;
            return true;
        }

        synchronized long lastAccessNanos() {
            return lastAccessNanos;
        }
    }
}
