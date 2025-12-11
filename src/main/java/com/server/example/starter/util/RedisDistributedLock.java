package com.server.example.starter.util;

import com.alipay.sofa.common.utils.StringUtil;
import com.server.example.starter.properties.DtxSagaServerProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import redis.clients.jedis.*;
import redis.clients.jedis.params.SetParams;

import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.*;

/**
 * Redis 分布式锁（支持可重入 + 自动续期）
 */
public class RedisDistributedLock {

    private static final Logger log = LoggerFactory.getLogger(RedisDistributedLock.class);

    // 解锁 Lua 脚本：仅当 value 一致时才删除 key
    private static final String RELEASE_LUA_SCRIPT =
            "if redis.call('get', KEYS[1]) == ARGV[1] then " +
                    "   return redis.call('del', KEYS[1]) " +
                    "else " +
                    "   return 0 " +
                    "end";

    private final JedisPool jedisPool;
    private volatile String lockKey;
    private volatile long expireMillis = 3000l;
    private volatile long retryIntervalMillis = 100l;
    private DtxSagaServerProperties dtxSagaServerProperties;

    // 自动续期线程池
    private final ScheduledExecutorService renewScheduler = Executors.newScheduledThreadPool(1, r -> {
        Thread t = new Thread(r, "redis-lock-renew");
        t.setDaemon(true);
        return t;
    });

    // 每个线程的锁状态
    private final ThreadLocal<LockData> threadLock = new ThreadLocal<>();

    private static class LockData {
        String token;
        int count; // 重入次数
        ScheduledFuture<?> renewTask; // 续期任务
    }

    public RedisDistributedLock(JedisPool jedisPool, DtxSagaServerProperties dtxSagaServerProperties) {
        this.jedisPool = Objects.requireNonNull(jedisPool, "jedisPool");
        this.dtxSagaServerProperties = Objects.requireNonNull(dtxSagaServerProperties, "dtxSagaServerProperties");

        if(dtxSagaServerProperties.getRedisLockExpireTimeMillis() != 0){
            this.expireMillis = dtxSagaServerProperties.getRedisLockExpireTimeMillis();
        }

        if (dtxSagaServerProperties.getRedisLockRetryIntervalMillis() != 0) {
            this.retryIntervalMillis = dtxSagaServerProperties.getRedisLockRetryIntervalMillis();
        }

    }

    /**
     * 阻塞直到获取锁（支持可重入）
     */
    public void lock() {
        LockData lockData = threadLock.get();
        if (lockData != null && isHeldByCurrentThread(lockData.token)) {
            lockData.count++;
            return;
        }

        String token = UUID.randomUUID().toString();
        while (!tryAcquire(token)) {
            sleepQuietly(retryIntervalMillis);
        }

        LockData newData = new LockData();
        newData.token = token;
        newData.count = 1;
        threadLock.set(newData);
        scheduleRenew(newData);
    }

    /**
     * 尝试在 timeoutMillis 内获取锁
     */
    public boolean tryLock(String lockKey, long timeoutMillis) {
        LockData lockData = threadLock.get();
        if (lockData != null && isHeldByCurrentThread(lockData.token)) {
            lockData.count++;
            return true;
        }

        long deadline = System.currentTimeMillis() + timeoutMillis;
        String token = UUID.randomUUID().toString();
        setLockKey(lockKey);

        while (System.currentTimeMillis() < deadline) {
            if (tryAcquire(token)) {
                LockData newData = new LockData();
                newData.token = token;
                newData.count = 1;
                threadLock.set(newData);
                scheduleRenew(newData);
                return true;
            }
            sleepQuietly(retryIntervalMillis);
        }
        return false;
    }

    /**
     * 释放锁（仅当前线程持有者可释放，支持重入计数）
     */
    public boolean unlock(String lockKey) {
        LockData data = threadLock.get();
        if (data == null) {
            throw new IllegalStateException("This thread does not hold the lock");
        }

        data.count--;
        if (data.count > 0) {
            return true; // 仍有重入层级
        }

        try (Jedis jedis = jedisPool.getResource()) {
            if(!StringUtil.isEmpty(lockKey)){
                setLockKey(lockKey);
            }

            Object result = jedis.eval(RELEASE_LUA_SCRIPT, 1, lockKey, data.token);
            boolean success = (result != null && (Long) result == 1L);
            if (success) {
                cancelRenew(data);
            } else {
                log.warn("Unlock failed: token mismatch or key expired. key={}, token={}", lockKey, data.token);
            }
            return success;
        } catch (Exception e) {
            throw new RuntimeException("Unlock failed", e);
        } finally {
            threadLock.remove();
        }
    }

    /**
     * 安全执行锁逻辑（自动加解锁）
     */
    public void withLock(Runnable task) {
        lock();
        try {
            task.run();
        } finally {
            unlock(null);
        }
    }

    /**
     * 内部：尝试获取锁
     */
    private boolean tryAcquire(String token) {
        try (Jedis jedis = jedisPool.getResource()) {
            SetParams params = new SetParams().nx().px(expireMillis);
            String res = jedis.set(lockKey, token, params);
            return "OK".equals(res);
        } catch (Exception e) {
            log.error("Redis error while acquiring lock", e);
            return false;
        }
    }

    /**
     * 检查当前线程是否持有锁
     */
    private boolean isHeldByCurrentThread(String token) {
        try (Jedis jedis = jedisPool.getResource()) {
            String val = jedis.get(lockKey);
            return token.equals(val);
        } catch (Exception e) {
            log.warn("Failed to check lock ownership", e);
            return false;
        }
    }

    /**
     * 启动自动续期任务
     */
    private void scheduleRenew(LockData data) {
        long period = expireMillis / 3; // 每 1/3 超时时间刷新
        ScheduledFuture<?> future = renewScheduler.scheduleAtFixedRate(() -> {
            try (Jedis jedis = jedisPool.getResource()) {
                String val = jedis.get(lockKey);
                if (data.token.equals(val)) {
                    jedis.pexpire(lockKey, expireMillis);
                    log.debug("Lock renewed: {}", lockKey);
                }
            } catch (Exception e) {
                log.warn("Failed to renew lock {}", lockKey, e);
            }
        }, period, period, TimeUnit.MILLISECONDS);
        data.renewTask = future;
    }

    /**
     * 取消续期任务
     */
    private void cancelRenew(LockData data) {
        if (data.renewTask != null) {
            data.renewTask.cancel(false);
        }
    }

    private static void sleepQuietly(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    public String currentToken() {
        LockData data = threadLock.get();
        return data != null ? data.token : null;
    }

    public void setLockKey(String lockKey) {
        this.lockKey = lockKey;
    }
}

