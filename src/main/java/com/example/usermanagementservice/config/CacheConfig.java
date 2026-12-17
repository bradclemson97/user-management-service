package com.example.usermanagementservice.config;

import org.springframework.cache.annotation.EnableCaching;
import org.springframework.context.annotation.Configuration;

/**
 * Enables Spring's caching abstraction. Kept out of the {@code @SpringBootApplication}
 * class so that test slices such as {@code @WebMvcTest}, which do not load cache
 * auto-configuration, can start without a {@code CacheManager}.
 */
@Configuration(proxyBeanMethods = false)
@EnableCaching
public class CacheConfig {
}
