package com.springverse.product.cache;

import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.cache.annotation.CachingConfigurer;
import org.springframework.cache.interceptor.CacheErrorHandler;
import org.springframework.cache.interceptor.LoggingCacheErrorHandler;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Role;

/**
 * When Redis fails, log and carry on: a read error counts as a miss (the method runs and hits the database),
 * a write error is skipped. The service gets slower but keeps working.
 *
 * <p>Kept apart from {@link CacheConfig} on purpose. Spring creates {@link CachingConfigurer} beans very early,
 * while it is still setting up its own infrastructure; a configurer with dependencies drags those beans along,
 * and they then miss some post-processing (proxies, metrics). So this class has no dependencies at all, and
 * is marked as an infrastructure bean, which tells Spring that being created early is expected.
 */
@Configuration(proxyBeanMethods = false)
@Role(BeanDefinition.ROLE_INFRASTRUCTURE)
public class CacheErrorHandlingConfig implements CachingConfigurer {

    @Override
    public CacheErrorHandler errorHandler() {
        return new LoggingCacheErrorHandler();
    }
}
