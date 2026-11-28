package com.springverse.order.audit;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.List;

@RestController
@RequestMapping("/api/audit")
public class AuditController {

    private final AuditService auditService;

    public AuditController(AuditService auditService) {
        this.auditService = auditService;
    }

    @GetMapping
    public List<AuditResponse> history(@RequestParam(defaultValue = "Order") String entityType,
                                       @RequestParam String entityId) {
        return auditService.history(entityType, entityId).stream()
                .map(e -> new AuditResponse(e.getAction(), e.getDetails(), e.getOccurredAt()))
                .toList();
    }

    public record AuditResponse(String action, String details, Instant occurredAt) {
    }
}
