package com.server.example.starter.properties;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * @author muhai
 * @version 1.0
 * @Class: TableInitializerProperties
 * @description: TODO
 * @date 2025/8/27 18:39
 */
@ConfigurationProperties(prefix = "s3c.dtx.saga.server")
public class DtxSagaServerProperties {
    //是否开启，初始化表功能，默认为false；
    private boolean enabled = false;
    //是否开启自动回复
    private boolean enabledRecovery = false;

    /** 恢复扫描间隔（分钟） */
    private long recoveryScanInterval = 5;

    /** 最大恢复重试次数 */
    private int maxRecoveryRetries = 1;

    //事务最大执行超时时间
    private int maxDtExecutionTime = 120000; // 2分钟

    private int recoveryTimeoutMillis;

    //用于控制过滤短期内刚启动的事务，防止应用重启之后，新开启的时候被误判为需要恢复的事务
    private int recoveryCandidateWindowMillis;

    // Redis 配置 host:port
    private String redisHost;

    private long redisLockExpireTimeMillis = 3000l; //30秒

    private long redisLockRetryIntervalMillis = 100l; //100毫秒

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public long getRecoveryScanInterval() {
        return recoveryScanInterval;
    }

    public void setRecoveryScanInterval(long recoveryScanInterval) {
        this.recoveryScanInterval = recoveryScanInterval;
    }

    public int getMaxRecoveryRetries() {
        return maxRecoveryRetries;
    }

    public void setMaxRecoveryRetries(int maxRecoveryRetries) {
        this.maxRecoveryRetries = maxRecoveryRetries;
    }

    public int getMaxDtExecutionTime() {
        return maxDtExecutionTime;
    }

    public void setMaxDtExecutionTime(int maxDtExecutionTime) {
        this.maxDtExecutionTime = maxDtExecutionTime;
    }

    public int getRecoveryTimeoutMillis() {
        return recoveryTimeoutMillis;
    }

    public void setRecoveryTimeoutMillis(int recoveryTimeoutMillis) {
        this.recoveryTimeoutMillis = recoveryTimeoutMillis;
    }

    public int getRecoveryCandidateWindowMillis() {
        return recoveryCandidateWindowMillis;
    }

    public boolean isEnabledRecovery() {
        return enabledRecovery;
    }

    public void setEnabledRecovery(boolean enabledRecovery) {
        this.enabledRecovery = enabledRecovery;
    }

    public void setRecoveryCandidateWindowMillis(int recoveryCandidateWindowMillis) {
        this.recoveryCandidateWindowMillis = recoveryCandidateWindowMillis;
    }

    public long getRedisLockExpireTimeMillis() {
        return redisLockExpireTimeMillis;
    }

    public void setRedisLockExpireTimeMillis(long redisLockExpireTimeMillis) {
        this.redisLockExpireTimeMillis = redisLockExpireTimeMillis;
    }

    public long getRedisLockRetryIntervalMillis() {
        return redisLockRetryIntervalMillis;
    }

    public void setRedisLockRetryIntervalMillis(long redisLockRetryIntervalMillis) {
        this.redisLockRetryIntervalMillis = redisLockRetryIntervalMillis;
    }

    public String getRedisHost() {
        return redisHost;
    }

    public void setRedisHost(String redisHost) {
        this.redisHost = redisHost;
    }
}