package com.springverse.order.audit;

import com.springverse.order.config.datasource.AuditDataSourceConfig;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * Every method names the audit transaction manager. Without it, Spring would use the primary (orders)
 * transaction manager, and the audit writes would not run in a transaction on their own database.
 */
@Service
public class AuditService {

    private final AuditRepository repository;

    public AuditService(AuditRepository repository) {
        this.repository = repository;
    }

    /** Throws {@code DataIntegrityViolationException} on commit if the entry's event id was already stored. */
    @Transactional(transactionManager = AuditDataSourceConfig.TRANSACTION_MANAGER)
    public void record(AuditEntry entry) {
        repository.save(entry);
    }

    @Transactional(transactionManager = AuditDataSourceConfig.TRANSACTION_MANAGER, readOnly = true)
    public List<AuditEntry> history(String entityType, String entityId) {
        return repository.findByEntityTypeAndEntityIdOrderByOccurredAtAsc(entityType, entityId);
    }
}
