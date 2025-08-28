package com.example.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * @author muhai
 * @version 1.0
 * @Class: TableInitializerProperties
 * @description: TODO
 * @date 2025/8/27 18:39
 */
@ConfigurationProperties(prefix = "s3c.table.initializer")
public class TableInitializerProperties {
    //是否开启，初始化表功能，默认为false；
    private boolean enabled = false;
    //存放需要自动创建表SQL语句的路径
    private String tablePath;

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public String getTablePath() {
        return tablePath;
    }

    public void setTablePath(String tablePath) {
        this.tablePath = tablePath;
    }
}