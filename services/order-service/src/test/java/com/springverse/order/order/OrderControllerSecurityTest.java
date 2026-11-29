package com.springverse.order.order;

import com.springverse.common.error.GlobalExceptionHandler;
import com.springverse.order.audit.AuditController;
import com.springverse.order.audit.AuditService;
import com.springverse.order.config.security.SecurityConfig;
import com.springverse.order.order.OrderDtos.CreateOrderRequest;
import com.springverse.order.order.OrderDtos.OrderResponse;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The web layer alone (no database, no Kafka, no Docker): token checks and ownership rules.
 * {@code jwt()} supplies an already-validated token with the claims and roles Keycloak would have issued.
 */
@WebMvcTest({OrderController.class, AuditController.class})
@Import({SecurityConfig.class, GlobalExceptionHandler.class})
class OrderControllerSecurityTest {

    @Autowired
    MockMvc mvc;

    @MockitoBean
    OrderService orderService;

    @MockitoBean
    AuditService auditService;

    /** Never called: jwt() bypasses decoding. Present because the resource server configuration needs one. */
    @MockitoBean
    JwtDecoder jwtDecoder;

    @Test
    void withoutATokenTheApiIsClosed() throws Exception {
        mvc.perform(get("/api/orders")).andExpect(status().isUnauthorized());
    }

    @Test
    void aCustomerAlwaysOrdersForThemselves() throws Exception {
        when(orderService.create(any())).thenReturn(order("alice"));

        mvc.perform(post("/api/orders").with(user("alice"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"customerId":"bob","items":[{"productId":"p1","quantity":1,"unitPrice":10}]}"""))
                .andExpect(status().isCreated());

        ArgumentCaptor<CreateOrderRequest> sent = ArgumentCaptor.forClass(CreateOrderRequest.class);
        verify(orderService).create(sent.capture());
        assertThat(sent.getValue().customerId()).isEqualTo("alice"); // "bob" from the body is ignored
    }

    @Test
    void anAdminMayOrderForSomeoneElse() throws Exception {
        when(orderService.create(any())).thenReturn(order("bob"));

        mvc.perform(post("/api/orders").with(admin())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"customerId":"bob","items":[{"productId":"p1","quantity":1,"unitPrice":10}]}"""))
                .andExpect(status().isCreated());

        ArgumentCaptor<CreateOrderRequest> sent = ArgumentCaptor.forClass(CreateOrderRequest.class);
        verify(orderService).create(sent.capture());
        assertThat(sent.getValue().customerId()).isEqualTo("bob");
    }

    @Test
    void someoneElsesOrderLooksLikeItDoesNotExist() throws Exception {
        OrderResponse bobsOrder = order("bob");
        when(orderService.get(bobsOrder.id())).thenReturn(bobsOrder);

        mvc.perform(get("/api/orders/{id}", bobsOrder.id()).with(user("alice"))).andExpect(status().isNotFound());
        mvc.perform(post("/api/orders/{id}/cancel", bobsOrder.id()).with(user("alice"))).andExpect(status().isNotFound());
        verify(orderService, never()).cancel(any());

        mvc.perform(get("/api/orders/{id}", bobsOrder.id()).with(user("bob"))).andExpect(status().isOk());
        mvc.perform(get("/api/orders/{id}", bobsOrder.id()).with(admin())).andExpect(status().isOk());
    }

    @Test
    void aCustomerListsOnlyTheirOwnOrders() throws Exception {
        mvc.perform(get("/api/orders").param("customerId", "bob").with(user("alice"))).andExpect(status().isOk());
        verify(orderService).findByCustomer("alice");
    }

    @Test
    void theAuditTrailIsForAdminsOnly() throws Exception {
        mvc.perform(get("/api/audit").param("entityId", "x").with(user("alice"))).andExpect(status().isForbidden());
        mvc.perform(get("/api/audit").param("entityId", "x").with(admin())).andExpect(status().isOk());
    }

    private static JwtRequestPostProcessor user(String username) {
        return jwt().jwt(token -> token.claim("preferred_username", username))
                .authorities(new SimpleGrantedAuthority("ROLE_customer"));
    }

    private static JwtRequestPostProcessor admin() {
        return jwt().jwt(token -> token.claim("preferred_username", "admin"))
                .authorities(new SimpleGrantedAuthority("ROLE_admin"));
    }

    private static OrderResponse order(String customerId) {
        return new OrderResponse(UUID.randomUUID(), customerId, OrderStatus.CREATED, new BigDecimal("10.00"),
                Instant.now(), List.of());
    }
}
