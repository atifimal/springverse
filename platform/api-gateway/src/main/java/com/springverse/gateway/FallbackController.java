package com.springverse.gateway;

import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import org.springframework.cloud.gateway.route.Route;
import org.springframework.cloud.gateway.support.ServerWebExchangeUtils;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ServerWebExchange;

import java.util.concurrent.TimeoutException;

/**
 * Where the routes' {@code CircuitBreaker} filters send a request that could not be served
 * ({@code fallbackUri: forward:/fallback} in {@code application.yml}). The gateway forwards internally, so
 * security has already run and a client cannot reach this path on its own.
 *
 * <p>The answer depends on what went wrong, which the filter leaves in an exchange attribute:
 * <ul>
 *   <li>the service took longer than the time limiter allows: <b>504</b>;</li>
 *   <li>the breaker is open, because the service failed repeatedly: <b>503</b> with {@code Retry-After}, and the
 *       service is not called at all until the breaker lets trial requests through;</li>
 *   <li>anything else (connection refused, no instance registered in Eureka): <b>503</b>.</li>
 * </ul>
 * All as RFC 9457 problem details, like the services' own errors.
 */
@RestController
public class FallbackController {

    @RequestMapping("/fallback")
    public ResponseEntity<ProblemDetail> fallback(ServerWebExchange exchange) {
        Throwable cause = exchange.getAttribute(ServerWebExchangeUtils.CIRCUITBREAKER_EXECUTION_EXCEPTION_ATTR);
        Route route = exchange.getAttribute(ServerWebExchangeUtils.GATEWAY_ROUTE_ATTR);
        String service = route != null ? route.getId() : "the service";

        if (cause instanceof TimeoutException) {
            return problem(HttpStatus.GATEWAY_TIMEOUT, "%s did not answer in time".formatted(service), null);
        }
        if (cause instanceof CallNotPermittedException) {
            return problem(HttpStatus.SERVICE_UNAVAILABLE,
                    "%s is failing; requests are paused for a few seconds (circuit breaker open)".formatted(service), "10");
        }
        return problem(HttpStatus.SERVICE_UNAVAILABLE, "%s is not available".formatted(service), null);
    }

    private static ResponseEntity<ProblemDetail> problem(HttpStatus status, String detail, String retryAfterSeconds) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
        ResponseEntity.BodyBuilder response = ResponseEntity.status(status);
        if (retryAfterSeconds != null) {
            response.header(HttpHeaders.RETRY_AFTER, retryAfterSeconds);
        }
        return response.body(problem);
    }
}
