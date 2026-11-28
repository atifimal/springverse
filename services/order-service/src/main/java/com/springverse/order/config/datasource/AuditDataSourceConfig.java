package com.springverse.order.config.datasource;

import com.zaxxer.hikari.HikariDataSource;
import jakarta.persistence.EntityManagerFactory;
import org.flywaydb.core.Flyway;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.orm.jpa.JpaTransactionManager;
import org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean;
import org.springframework.transaction.PlatformTransactionManager;

import javax.sql.DataSource;

/**
 * The <b>secondary</b> datasource: the {@code audit_db} database.
 *
 * <p>The same stack as {@link OrdersDataSourceConfig}, minus {@code @Primary}. Code that writes here has to
 * name the transaction manager explicitly:
 * <pre>
 *   &#64;Transactional(transactionManager = AuditDataSourceConfig.TRANSACTION_MANAGER)
 * </pre>
 * Forgetting that is the classic multi-datasource bug: the method runs inside the <i>orders</i> transaction,
 * and the audit repository's writes are not covered by it.
 */
@Configuration(proxyBeanMethods = false)
@EnableJpaRepositories(
        basePackages = "com.springverse.order.audit",
        entityManagerFactoryRef = AuditDataSourceConfig.ENTITY_MANAGER_FACTORY,
        transactionManagerRef = AuditDataSourceConfig.TRANSACTION_MANAGER)
public class AuditDataSourceConfig {

    public static final String ENTITY_MANAGER_FACTORY = "auditEntityManagerFactory";
    public static final String TRANSACTION_MANAGER = "auditTransactionManager";

    @Bean
    @ConfigurationProperties("app.datasource.audit")
    public HikariDataSource auditDataSource() {
        return new HikariDataSource();
    }

    @Bean(initMethod = "migrate")
    public Flyway auditFlyway(@Qualifier("auditDataSource") DataSource dataSource) {
        return Flyway.configure()
                .dataSource(dataSource)
                .locations("classpath:db/migration/audit")
                .load();
    }

    @Bean(name = ENTITY_MANAGER_FACTORY)
    public LocalContainerEntityManagerFactoryBean auditEntityManagerFactory(
            @Qualifier("auditDataSource") DataSource dataSource,
            @Qualifier("auditFlyway") Flyway flyway) {
        return JpaSupport.entityManagerFactory(dataSource, "audit", "com.springverse.order.audit");
    }

    @Bean(name = TRANSACTION_MANAGER)
    public PlatformTransactionManager auditTransactionManager(
            @Qualifier(ENTITY_MANAGER_FACTORY) EntityManagerFactory entityManagerFactory) {
        return new JpaTransactionManager(entityManagerFactory);
    }
}
