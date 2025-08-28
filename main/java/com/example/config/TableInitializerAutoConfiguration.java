package com.example.config;

import com.example.service.TableInitializerService;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * @author muhai
 * @version 1.0
 * @Class: TableInitializerAutoConfiguration
 * @description: TODO
 * @date 2025/8/27 18:42
 */
import javax.sql.DataSource;

@Configuration
@ConditionalOnClass(DataSource.class)
@ConditionalOnBean(DataSource.class)
@EnableConfigurationProperties(TableInitializerProperties.class)
@ConditionalOnProperty(prefix = "s3c.table.initializer", name = "enabled", havingValue = "true", matchIfMissing = true)
public class TableInitializerAutoConfiguration {

    private final TableInitializerProperties properties;

    public TableInitializerAutoConfiguration(TableInitializerProperties properties) {
        this.properties = properties;
    }

    @Bean
    @ConditionalOnMissingBean
    public TableInitializerService tableInitializerService(DataSource dataSource) {
        return new TableInitializerService(dataSource, properties.getTablePath());
    }
}