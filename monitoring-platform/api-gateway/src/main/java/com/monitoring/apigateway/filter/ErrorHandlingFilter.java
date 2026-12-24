package com.monitoring.apigateway.filter;

import io.netty.channel.ConnectTimeoutException;
import io.netty.handler.timeout.ReadTimeoutException;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.net.ConnectException;
import java.net.UnknownHostException;
import java.net.SocketTimeoutException;
import java.nio.channels.ClosedChannelException;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeoutException;

/** Converts downstream connection/timeout failures into safe 503/504 responses. */
@Component
public class ErrorHandlingFilter implements GlobalFilter, Ordered {

    @Override
    public int getOrder() {
        return Ordered.HIGHEST_PRECEDENCE + 20;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        return chain.filter(exchange).onErrorResume(error -> {
            if (exchange.getResponse().isCommitted()) return Mono.error(error);
            HttpStatus status = resolveStatus(error);
            if (status == null) return Mono.error(error);

            String correlationId = exchange.getAttributeOrDefault(
                CorrelationIdFilter.EXCHANGE_ATTRIBUTE, "unknown");
            String body = "{\"status\":" + status.value()
                + ",\"error\":\"" + (status == HttpStatus.SERVICE_UNAVAILABLE
                    ? "service_unavailable" : "gateway_timeout")
                + "\",\"correlationId\":\"" + correlationId + "\"}";
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponse().setStatusCode(status);
            exchange.getResponse().getHeaders().setContentType(MediaType.APPLICATION_JSON);
            exchange.getResponse().getHeaders().setContentLength(bytes.length);
            DataBuffer buffer = exchange.getResponse().bufferFactory().wrap(bytes);
            return exchange.getResponse().writeWith(Mono.just(buffer));
        });
    }

    private HttpStatus resolveStatus(Throwable error) {
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            if (cause instanceof ConnectException || cause instanceof ConnectTimeoutException
                || cause instanceof UnknownHostException || cause instanceof ClosedChannelException) {
                return HttpStatus.SERVICE_UNAVAILABLE;
            }
            if (cause instanceof TimeoutException || cause instanceof ReadTimeoutException
                || cause instanceof SocketTimeoutException) {
                return HttpStatus.GATEWAY_TIMEOUT;
            }
            String message = cause.getMessage();
            if (message != null) {
                String normalized = message.toLowerCase(java.util.Locale.ROOT);
                if (normalized.contains("connection refused") || normalized.contains("connection reset")) {
                    return HttpStatus.SERVICE_UNAVAILABLE;
                }
                if (normalized.contains("timed out") || normalized.contains("timeout")) {
                    return HttpStatus.GATEWAY_TIMEOUT;
                }
            }
        }
        return null;
    }
}
