package com.springverse.gateway;

import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.cloud.gateway.filter.ratelimit.KeyResolver;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.net.InetSocketAddress;
import java.security.Principal;
import java.util.Optional;

/**
 * Who a client is, for rate limiting: the user name for logged-in users, the IP address otherwise. Security
 * runs before the gateway filters, so the principal is already known here.
 *
 * <ul>
 *   <li>{@link #clientKeyResolver()}: the key for the gateway's {@code RequestRateLimiter} (a token bucket per
 *       key in Redis, configured in {@code application.yml}).</li>
 *   <li>{@link #clientIdHeader()}: passes the same key to the services as {@code X-Client-Id}. Any value the
 *       client sent is replaced, so it cannot be spoofed. Without this, product-service's own limiter would see
 *       the gateway's address on every request and lump all users together.</li>
 * </ul>
 */
@Configuration(proxyBeanMethods = false)
public class RateLimitConfig {

    public static final String CLIENT_ID_HEADER = "X-Client-Id";

    @Bean
    public KeyResolver clientKeyResolver() {
        return RateLimitConfig::clientKey;
    }

    @Bean
    @Order(0)
    public GlobalFilter clientIdHeader() {
        return (exchange, chain) -> clientKey(exchange)
                .map(key -> exchange.mutate()
                        .request(request -> request.headers(headers -> headers.set(CLIENT_ID_HEADER, key)))
                        .build())
                .flatMap(chain::filter);
    }

    static Mono<String> clientKey(ServerWebExchange exchange) {
        return exchange.getPrincipal()
                .map(Principal::getName)
                .map(name -> "user:" + name)
                .switchIfEmpty(Mono.fromSupplier(() -> "ip:" + Optional.ofNullable(exchange.getRequest().getRemoteAddress())
                        .map(InetSocketAddress::getHostString)
                        .orElse("unknown")));
    }
}
