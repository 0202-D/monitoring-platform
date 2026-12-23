package com.monitoring.apigateway.filter;

import org.junit.jupiter.api.Test;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.http.server.reactive.ServerHttpResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.net.InetSocketAddress;
import java.net.URI;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class RateLimitUnitTest {

    @Test
    void tokenBucketAllowsBurstThenRejectsExcessRequest() {
        RateLimitFilter.Bucket bucket = new RateLimitFilter.Bucket(0.01, 1);
        assertThat(bucket.tryConsume()).isTrue();
        assertThat(bucket.tryConsume()).isFalse();
    }

    @Test
    void filterReturns429WhenClientExceedsBurst() {
        ServerWebExchange exchange = mock(ServerWebExchange.class);
        ServerHttpRequest request = mock(ServerHttpRequest.class);
        ServerHttpResponse response = mock(ServerHttpResponse.class);
        GatewayFilterChain chain = mock(GatewayFilterChain.class);
        when(exchange.getRequest()).thenReturn(request);
        when(exchange.getResponse()).thenReturn(response);
        when(response.getHeaders()).thenReturn(new HttpHeaders());
        when(request.getURI()).thenReturn(URI.create("http://localhost/api/monitors"));
        when(request.getMethod()).thenReturn(HttpMethod.GET);
        when(request.getRemoteAddress()).thenReturn(new InetSocketAddress("127.0.0.1", 12345));
        when(response.setComplete()).thenReturn(Mono.empty());
        when(chain.filter(any())).thenReturn(Mono.empty());

        RateLimitFilter filter = new RateLimitFilter(true, 0.01, 1);
        filter.filter(exchange, chain).block();
        filter.filter(exchange, chain).block();

        verify(chain, times(1)).filter(any());
        verify(response).setStatusCode(HttpStatus.TOO_MANY_REQUESTS);
        verify(response).setComplete();
    }

    @Test
    void disabledFilterPassesThrough() {
        ServerWebExchange exchange = mock(ServerWebExchange.class);
        GatewayFilterChain chain = mock(GatewayFilterChain.class);
        when(chain.filter(any())).thenReturn(Mono.empty());

        RateLimitFilter filter = new RateLimitFilter(false, 10, 20);
        filter.filter(exchange, chain).block();

        verify(chain).filter(exchange);
    }

    @Test
    void rejectsInvalidRateConfiguration() {
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> new RateLimitFilter(true, 0, 1))
            .isInstanceOf(IllegalArgumentException.class);
    }
}
