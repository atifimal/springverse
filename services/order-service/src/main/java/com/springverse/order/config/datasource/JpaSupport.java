package com.springverse.order.config.datasource;

import org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean;
import org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter;

import javax.sql.DataSource;
import java.util.Map;

/** Builds an entity manager factory the same way for every datasource, so the two configs stay in step. */
final class JpaSupport {

    private JpaSupport() {
    }

    static LocalContainerEntityManagerFactoryBean entityManagerFactory(
            DataSource dataSource, String persistenceUnit, String... entityPackages) {
        var factory = new LocalContainerEntityManagerFactoryBean();
        factory.setDataSource(dataSource);
        factory.setPersistenceUnitName(persistenceUnit);
        factory.setPackagesToScan(entityPackages);
        factory.setJpaVendorAdapter(new HibernateJpaVendorAdapter());
        factory.setJpaPropertyMap(Map.of(
                // Flyway owns the schema; Hibernate only checks that the entities match it.
                "hibernate.hbm2ddl.auto", "validate",
                "hibernate.jdbc.time_zone", "UTC"));
        return factory;
    }
}
