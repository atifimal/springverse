package com.springverse.order.audit;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

/** Bound to the <i>audit</i> datasource because it sits in the package {@code AuditDataSourceConfig} scans. */
public interface AuditRepository extends JpaRepository<AuditEntry, Long> {

    List<AuditEntry> findByEntityTypeAndEntityIdOrderByOccurredAtAsc(String entityType, String entityId);
}
