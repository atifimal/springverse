package com.springverse.order.config.datasource;

import com.zaxxer.hikari.HikariDataSource;
import jakarta.persistence.EntityManagerFactory;
import org.flywaydb.core.Flyway;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.orm.jpa.JpaTransactionManager;
import org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean;
import org.springframework.transaction.PlatformTransactionManager;

import javax.sql.DataSource;

/**
 * The <b>primary</b> datasource: the {@code orders_db} database.
 *
 * <p>A full persistence stack is built for it by hand, which is what a second datasource requires:
 * <pre>
 *   DataSource  →  Flyway (migrations)  →  EntityManagerFactory  →  TransactionManager
 *                                                  ↑
 *          repositories in com.springverse.order.order and .outbox
 * </pre>
 *
 * <p>The outbox table sits in this database on purpose: an order and its outbox event are saved in one local
 * transaction, which is the whole point of the Transactional Outbox pattern.
 *
 * <p>Everything here is {@link Primary}, so a plain {@code @Transactional} or an un-qualified
 * {@code DataSource} injection means "orders". The audit database must be asked for by name; see
 * {@link AuditDataSourceConfig}.
 */
@Configuration(proxyBeanMethods = false)
@EnableJpaRepositories(
        basePackages = {"com.springverse.order.order", "com.springverse.order.outbox"},
        entityManagerFactoryRef = OrdersDataSourceConfig.ENTITY_MANAGER_FACTORY,
        transactionManagerRef = OrdersDataSourceConfig.TRANSACTION_MANAGER)
public class OrdersDataSourceConfig {

    public static final String ENTITY_MANAGER_FACTORY = "ordersEntityManagerFactory";
    public static final String TRANSACTION_MANAGER = "ordersTransactionManager";

    /**
     * Binds {@code app.datasource.orders.*} straight onto Hikari's own properties
     * ({@code jdbc-url}, {@code username}, {@code maximum-pool-size}, ...).
     */
    @Bean
    @Primary
    @ConfigurationProperties("app.datasource.orders")
    public HikariDataSource ordersDataSource() {
        return new HikariDataSource();
    }

    /** Migrations live in {@code db/migration/orders} and only ever touch this database. */
    @Bean(initMethod = "migrate")
    public Flyway ordersFlyway(@Qualifier("ordersDataSource") DataSource dataSource) {
        return Flyway.configure()
                .dataSource(dataSource)
                .locations("classpath:db/migration/orders")
                .load();
    }

    /**
     * Taking the {@link Flyway} bean as a parameter forces migrations to run first, so Hibernate's
     * {@code validate} step sees the final schema.
     */
    @Bean(name = ENTITY_MANAGER_FACTORY)
    @Primary
    public LocalContainerEntityManagerFactoryBean ordersEntityManagerFactory(
            @Qualifier("ordersDataSource") DataSource dataSource,
            @Qualifier("ordersFlyway") Flyway flyway) {
        return JpaSupport.entityManagerFactory(dataSource, "orders",
                "com.springverse.order.order", "com.springverse.order.outbox");
    }

    @Bean(name = TRANSACTION_MANAGER)
    @Primary
    public PlatformTransactionManager ordersTransactionManager(
            @Qualifier(ENTITY_MANAGER_FACTORY) EntityManagerFactory entityManagerFactory) {
        return new JpaTransactionManager(entityManagerFactory);
    }
}
