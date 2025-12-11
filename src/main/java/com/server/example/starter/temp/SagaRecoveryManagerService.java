package com.server.example.starter.temp;

import com.alipay.dtx.common.util.CollectionUtil;
import com.server.example.starter.properties.DtxSagaServerProperties;
import com.server.example.starter.util.RedisDistributedLock;
import io.seata.saga.engine.StateMachineEngine;
import io.seata.saga.statelang.domain.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.ApplicationListener;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.stereotype.Component;

import java.lang.reflect.Field;
import java.util.*;
import java.util.concurrent.*;
import java.util.stream.Collectors;

/**
 * Saga事务恢复管理器，负责从数据库恢复事务状态并协调重试
 * <p>
 * 说明：
 * - 依赖 DtxSagaServerProperties 提供一些参数：
 * - getRecoveryScanInterval()       : 扫描间隔 ms
 * - getMaxRecoveryRetries()         : 最大重试次数
 * - getRecoveryTimeoutMillis()      : 事务被认为超时的阈值 ms（用于检测长时间运行）
 * - getRecoveryCandidateWindowMillis(): 最近多早之前创建的事务才被认为是候选（可选）
 */
public class SagaRecoveryManagerService implements ApplicationListener<ApplicationReadyEvent> {

    private static final Logger logger = LoggerFactory.getLogger(SagaRecoveryManagerService.class);

    private final DtxSagaServerProperties properties;
    private final StateMachineEngine stateMachineEngine;
    private final SagaStoreDaoImpl sagaStoreDao;

    private final RedisDistributedLock redisDistributedLock;

    /** 扫描调度器（单线程） */
    private ScheduledExecutorService recoveryScheduler;

    /** 恢复执行线程池（固定大小，避免阻塞扫描） */
    private ExecutorService recoveryExecutor;

    /** 清理调度器 */
    private final ScheduledExecutorService cleanupScheduler = Executors.newScheduledThreadPool(1,
            r -> new Thread(r, "recovery-cleanup-scheduler"));

    private volatile boolean isRecoveryRunning = false;
    private final Set<String> recoveringTransactions = Collections.newSetFromMap(new ConcurrentHashMap<>());
    private final Map<String, TransactionRecoveryInfo> recoveryInfoMap = new ConcurrentHashMap<>();

    public SagaRecoveryManagerService(DtxSagaServerProperties properties,
                                      StateMachineEngine stateMachineEngine,
                                      SagaStoreDaoImpl sagaStoreDao,
                                      RedisDistributedLock redisDistributedLock) {
        this.properties = Objects.requireNonNull(properties);
        this.stateMachineEngine = Objects.requireNonNull(stateMachineEngine);
        this.sagaStoreDao = Objects.requireNonNull(sagaStoreDao);
        this.redisDistributedLock = Objects.requireNonNull(redisDistributedLock);
    }

    @Override
    public void onApplicationEvent(ApplicationReadyEvent event) {
        if (!properties.isEnabledRecovery()) {
            logger.info("未开启事务恢复功能！！！");
            return;
        }

        // 应用启动后自动启动恢复服务
        try {
            startRecovery();
        } catch (Exception e) {
            logger.error("Failed to start recovery service on application ready", e);
            stopRecovery();
        }
    }

    /**
     * 启动恢复服务
     */
    public synchronized void startRecovery() {
        if (isRecoveryRunning) {
            logger.warn("Recovery service is already running");
            return;
        }

        logger.info("Starting Saga recovery service...");

        // 扫描线程池：单线程调度
        recoveryScheduler = Executors.newScheduledThreadPool(1, r -> new Thread(r, "saga-recovery-scanner"));

        // 恢复线程池：固定大小（默认 CPU 核心数），防止单个事务卡死影响整体
        int poolSize = Math.max(4, Runtime.getRuntime().availableProcessors());
        recoveryExecutor = Executors.newFixedThreadPool(poolSize, r -> new Thread(r, "saga-recovery-executor"));

        long interval = properties.getRecoveryScanInterval() > 0 ? properties.getRecoveryScanInterval() : 10_000L;
        recoveryScheduler.scheduleAtFixedRate(this::scanAndRecoverTransactions, 0, interval, TimeUnit.MINUTES);

        isRecoveryRunning = true;
        logger.info("Saga recovery service started, scanInterval={}ms, executorPoolSize={}", interval, poolSize);
    }

    /**
     * 停止恢复服务
     */
    public synchronized void stopRecovery() {
        if (!isRecoveryRunning) {
            logger.warn("Recovery service is not running");
            return;
        }

        logger.info("Stopping Saga recovery service...");

        recoveryScheduler.shutdownNow();
        if (recoveryExecutor != null) {
            recoveryExecutor.shutdownNow();
        }
        cleanupScheduler.shutdownNow();

        recoveringTransactions.clear();
        recoveryInfoMap.clear();
        isRecoveryRunning = false;
        logger.info("Saga recovery service stopped successfully");
    }

    /**
     * 扫描并恢复需要处理的事务
     */
    private void scanAndRecoverTransactions() {
        try {
            // 1. 从数据库查询需要恢复的事务
            List<String> transactionsToRecover = findTransactionsForRecovery();

            if (CollectionUtil.isEmpty(transactionsToRecover)) {
                logger.debug("No transactions need recovery at this time");
                return;
            }

            logger.info("Found {} transactions that need recovery", transactionsToRecover.size());

            // 2. 处理每个需要恢复的事务
            for (String txId : transactionsToRecover) {
                if (shouldSkipRecovery(txId)) {
                    continue;
                }

                try {
                    if(redisDistributedLock.tryLock(txId, properties.getRedisLockExpireTimeMillis())) {
                        logger.info("Acquired recovery lock for transaction {}", txId);
                        // 使用独立的恢复执行线程池
                        recoveryExecutor.execute(() -> startTransactionRecovery(txId));
                    } else {
                        logger.info("Could not acquire recovery lock for transaction {}, skipping", txId);
                    }
                } catch (RejectedExecutionException rex) {
                    logger.warn("Recovery executor rejected task for txId {}", txId);
                    updateRecoveryInfo(txId, "PENDING", "Rejected by executor");
                }finally {
                    redisDistributedLock.unlock(txId);
                }
            }
        } catch (Exception e) {
            logger.error("Error during recovery scan", e);
        }
    }

    /**
     * 从数据库查询需要恢复的事务
     * <p>
     * 在 dtx_state_machine_inst 中：status != SU and compensation_status != SU
     * <p>
     * 注意：下面的 SQL 只是示例，你可以根据实际表结构、字段和业务调整。
     */
    private List<String> findTransactionsForRecovery() {
        try {
            long nowMillis = System.currentTimeMillis();
            long timeoutMillis = properties.getRecoveryTimeoutMillis() > 0 ? properties.getRecoveryTimeoutMillis() : 30 * 60 * 1000L;
            long cutoff = nowMillis - timeoutMillis;

            // 查询 1: state machine instance 标记为正在运行且开始时间超过超时阈值
            List<StateMachineInstance> activityRunningList = sagaStoreDao.queryExcepActivity(cutoff);

            Set<String> combined = new LinkedHashSet<>();
            if (!CollectionUtil.isEmpty(activityRunningList))
                combined.addAll(activityRunningList.stream().map(StateMachineInstance::getId).collect(Collectors.toSet()));

            // 过滤短期内刚启动的（可选）
            long candidateWindow = properties.getRecoveryCandidateWindowMillis() > 0 ? properties.getRecoveryCandidateWindowMillis() : 0L;
            if (candidateWindow > 0) {
                long earliestAllowed = nowMillis - candidateWindow;
                Iterator<String> it = combined.iterator();
                while (it.hasNext()) {
                    String id = it.next();
                    try {
                        StateMachineInstance stateMachineInstance = sagaStoreDao.queryActiveActivity(id);
                        if(stateMachineInstance == null){
                            logger.error("No state machine instance found for id {}", id);
                            continue;
                        }

                        Date start = stateMachineInstance.getGmtStarted();
                        if (start != null && start.getTime() >= earliestAllowed) {
                            it.remove();
                        }
                    } catch (EmptyResultDataAccessException ignore) {
                        it.remove();
                    } catch (Exception ex) {
                        logger.warn("failed to fetch gmt_started for id {}, ignoring window filter", id, ex);
                    }
                }
            }

            return new ArrayList<>(combined);

        } catch (Exception e) {
            logger.error("Error querying transactions for recovery", e);
            return Collections.emptyList();
        }
    }

    /**
     * 判断是否应该跳过某个事务的恢复
     */
    private boolean shouldSkipRecovery(String txId) {
        // 1. 检查是否正在恢复中
        if (recoveringTransactions.contains(txId)) {
            logger.debug("Transaction {} is already being recovered, skipping", txId);
            return true;
        }

        // 2. 检查恢复次数是否超过限制
        TransactionRecoveryInfo info = recoveryInfoMap.get(txId);

        // *** 修改点：超过最大次数 -> 提交强制回滚任务
        if (info != null && info.recoveryAttempts >= properties.getMaxRecoveryRetries()) {
            logger.warn("Transaction {} has exceeded maximum recovery attempts ({}), force rollback",
                    txId, properties.getMaxRecoveryRetries());
            try {
                recoveryExecutor.execute(() -> forceRollbackTransaction(txId));
            } catch (RejectedExecutionException rex) {
                logger.error("Force rollback task rejected for txId {}", txId, rex);
                updateRecoveryInfo(txId, "FAILED", "Force rollback rejected by executor");
            }
            return true;
        }

        // 3. 检查是否还未到下次重试时间
        if (info != null && info.nextRecoveryTime > System.currentTimeMillis()) {
            logger.debug("Transaction {} not yet ready for next recovery attempt, skipping", txId);
            return true;
        }

        return false;
    }

    /**
     * 强制回滚事务（超过最大重试次数时调用）
     */
    private void forceRollbackTransaction(String txId) {
        recoveringTransactions.add(txId);
        updateRecoveryInfo(txId, "PROCESSING", "Force rollback after exceeding max retries");

        try {
            logger.info("Force rollback for transaction {}", txId);

            TransactionState transactionState = loadTransactionStateFromDB(txId);
            if (transactionState == null) {
                logger.warn("Transaction {} state not found in database during force rollback", txId);
                updateRecoveryInfo(txId, "FAILED", "Transaction state not found during force rollback");
                return;
            }

            StateMachineInstance inst = stateMachineEngine.compensate(txId, null);
            handleResult(inst, txId, false);

        } catch (Exception e) {
            logger.error("Force rollback failed for transaction: {}", txId, e);
            updateRecoveryInfo(txId, "FAILED", "Force rollback failed: " + e.getMessage());
        } finally {
            recoveringTransactions.remove(txId);
        }
    }

    /**
     * 开始事务恢复流程（同步执行恢复决策）
     */
    private void startTransactionRecovery(String txId) {
        recoveringTransactions.add(txId);
        updateRecoveryInfo(txId, "PROCESSING", "Starting recovery process");

        try {
            // 1. 从数据库加载事务的完整状态
            TransactionState transactionState = loadTransactionStateFromDB(txId);
            if (transactionState == null) {
                logger.warn("Transaction {} state not found in database, skipping recovery", txId);
                updateRecoveryInfo(txId, "FAILED", "Transaction state not found in database");
                return;
            }

            // 2. 根据事务状态决定执行提交还是回滚
            if (shouldCommitTransaction(transactionState)) {
                logger.info("Recovering transaction {} with COMMIT", txId);
                StateMachineInstance inst = stateMachineEngine.forward(txId, null);
                handleResult(inst, txId, true);
            } else {
                logger.info("Recovering transaction {} with ROLLBACK", txId);
                StateMachineInstance inst = stateMachineEngine.compensate(txId, null);
                handleResult(inst, txId, false);
            }
        } catch (Exception e) {
            logger.error("Failed to recover transaction: {}", txId, e);
            updateRecoveryInfo(txId, "FAILED", "Recovery failed: " + e.getMessage());
        } finally {
            recoveringTransactions.remove(txId);
        }
    }

    private void handleResult(StateMachineInstance inst, String txId, boolean commit) {
        if (inst == null) {
            updateRecoveryInfo(txId, "FAILED", "engine returned null");
            return;
        }
        if (ExecutionStatus.SU.equals(inst.getStatus()) && inst.getCompensationStatus() == null) {
            updateRecoveryInfo(txId, "COMPLETED", (commit ? "Commit" : "Rollback") + " success");
        } else {
            String errCode = (String) inst.getContext().get(DomainConstants.VAR_NAME_STATEMACHINE_ERROR_CODE);
            String errMsg = (String) inst.getContext().get(DomainConstants.VAR_NAME_STATEMACHINE_ERROR_MSG);
            updateRecoveryInfo(txId, "FAILED",
                    (commit ? "Commit" : "Rollback") + " failed, errCode=" + errCode + ", msg=" + errMsg);
        }
    }

    /**
     * 从数据库加载事务状态（聚合 dtx_state_machine_inst 与 dtx_state_inst）
     */
    private TransactionState loadTransactionStateFromDB(String txId) {
        TransactionState transactionState = new TransactionState();
        transactionState.txId = txId;
        try {
            // 读取 state machine instance（主事务）
            StateMachineInstance stateMachineInstance = sagaStoreDao.queryActiveActivity(txId);
            if (stateMachineInstance == null) {
                logger.warn("No state machine instance found for id {}", txId);
                return null;
            }

            transactionState.createTime = Optional.ofNullable(stateMachineInstance.getGmtStarted()).map(Date::getTime).orElse(0L);
            transactionState.globalState = stateMachineInstance.getStatus().getStatusString();
            transactionState.businessType = stateMachineInstance.getMachineId();
            transactionState.startParams = stateMachineInstance.getStartParams();

            List<StateInstance> branchInstances = sagaStoreDao.queryStateInstanceByTxid(txId);
            List<Map<String, Object>> branchRows = branchInstances.stream().map(instance -> {
                Map<String, Object> map = new HashMap<>();
                for (Field field : StateInstance.class.getDeclaredFields()) {
                    field.setAccessible(true);
                    try {
                        map.put(field.getName(), field.get(instance));
                    } catch (IllegalAccessException e) {
                        logger.error("convert state instance to map error", e);
                    }
                }
                return map;
            }).collect(Collectors.toList());

            Map<String, String> branchStates = new HashMap<>();
            if (!CollectionUtil.isEmpty(branchInstances)) {
                for (Map<String, Object> row : branchRows) {
                    String name = (String) Optional.ofNullable(row.get("name")).orElse(UUID.randomUUID().toString());
                    String status = (String) Optional.ofNullable(row.get("status")).orElse(ExecutionStatus.UN.getStatusString());
                    branchStates.put(name, status);
                }
            }
            transactionState.branchStates = branchStates;

            // timeout: 如果主表没有存储 timeout，则使用 properties 提供的默认超时
            transactionState.timeout = properties.getRecoveryTimeoutMillis() > 0 ? properties.getRecoveryTimeoutMillis() : 30 * 60 * 1000L;

            return transactionState;
        } catch (EmptyResultDataAccessException e) {
            logger.info("No state machine instance found for id {}", txId);
            return null;
        } catch (Exception e) {
            logger.error("Failed to load transaction state from DB: {}", txId, e);
            return null;
        }
    }

    /**
     * 判断事务是否应该提交
     * 根据业务逻辑判断：
     * 1. 如果全局事务状态是已提交（例如 COMMITTED/SU）则执行提交
     * 2. 如果所有分支都成功，则执行提交
     * 3. 如果超时但大部分分支成功，可能也需要提交（此逻辑可按需调整）
     * 4. 否则执行回滚
     */
    private boolean shouldCommitTransaction(TransactionState state) {
        if (state == null) return false;

        if (ExecutionStatus.SU.getStatusString().equalsIgnoreCase(state.globalState)) {
            return true;
        }

        if (areAllBranchesSuccessful(state)) {
            return true;
        }

        //如果大多数分支成功且已超过 timeout，则允许提交（可按需修改）
        if (state.branchStates != null && !state.branchStates.isEmpty()) {
            long successCount = state.branchStates.values().stream().filter(s -> "SU".equalsIgnoreCase(s)).count();
            if (successCount * 2 >= state.branchStates.size()) {
                long age = System.currentTimeMillis() - state.createTime;
                if (age >= state.timeout) {
                    logger.info("Transaction {} aged {}ms and majority branches succeeded -> commit", state.txId, age);
                    return true;
                }
            }
        }

        return false;
    }

    /**
     * 检查所有分支是否都成功
     */
    private boolean areAllBranchesSuccessful(TransactionState state) {
        if (state.branchStates == null || state.branchStates.isEmpty()) {
            return false;
        }

        return state.branchStates.values().stream().allMatch(branchState -> ExecutionStatus.SU.getStatusString().equalsIgnoreCase(branchState));
    }

    /**
     * 更新恢复信息
     */
    private void updateRecoveryInfo(String txId, String state, String errorMessage) {
        TransactionRecoveryInfo info = recoveryInfoMap.computeIfAbsent(txId, k -> new TransactionRecoveryInfo());
        info.txId = txId;

        if ("PROCESSING".equalsIgnoreCase(state)) {
            info.recoveryAttempts++;
            info.lastRecoveryTime = System.currentTimeMillis();
            // 设置下次重试时间（指数退避）
            long nextDelay = calculateNextRetryDelay(info.recoveryAttempts);
            info.nextRecoveryTime = info.lastRecoveryTime + nextDelay;
        } else if ("FAILED".equalsIgnoreCase(state)) {
            info.lastRecoveryTime = System.currentTimeMillis();
            // 失败后也设置重试时间（指数退避）
            long nextDelay = calculateNextRetryDelay(info.recoveryAttempts + 1);
            info.nextRecoveryTime = info.lastRecoveryTime + nextDelay;

            // 失败信息保留 10 分钟，便于观测
            cleanupScheduler.schedule(() -> recoveryInfoMap.remove(txId), 10, TimeUnit.MINUTES);

        } else if ("COMPLETED".equalsIgnoreCase(state)) {
            info.lastRecoveryTime = System.currentTimeMillis();
            info.nextRecoveryTime = Long.MAX_VALUE;

            // 成功事务立即清理，避免占用内存
            recoveryInfoMap.remove(txId);
        }

        info.recoveryState = state;
        info.errorMessage = errorMessage;

        // 如果恢复完成或失败，清理过期的恢复信息（定时清理）
        if ("COMPLETED".equalsIgnoreCase(state) || "FAILED".equalsIgnoreCase(state)) {
            cleanupScheduler.schedule(() -> recoveryInfoMap.remove(txId), 1, TimeUnit.HOURS);
        }
    }

    /**
     * 计算下次重试延迟（指数退避）
     */
    private long calculateNextRetryDelay(int attempt) {
        long baseDelay = 5_000L; // 5秒基础延迟
        long maxDelay = 300_000L; // 5分钟最大延迟
        long delay = baseDelay * (1L << Math.min(attempt - 1, 6)); // 最多放大到 5*64=320s
        return Math.min(delay, maxDelay);
    }

    /**
     * 获取恢复统计信息
     */
    public Map<String, Object> getRecoveryStats() {
        Map<String, Object> stats = new HashMap<>();
        stats.put("isRecoveryRunning", isRecoveryRunning);
        stats.put("recoveringTransactionCount", recoveringTransactions.size());
        stats.put("trackedRecoveryInfoCount", recoveryInfoMap.size());
        stats.put("recoveryScanInterval", properties.getRecoveryScanInterval());

        long pendingCount = recoveryInfoMap.values().stream()
                .filter(info -> "PENDING".equalsIgnoreCase(info.recoveryState))
                .count();
        stats.put("pendingRecoveryCount", pendingCount);

        return stats;
    }

    /**
     * 获取指定事务的恢复信息
     */
    public Map<String, Object> getTransactionRecoveryInfo(String txId) {
        TransactionRecoveryInfo info = recoveryInfoMap.get(txId);
        if (info == null) {
            return Collections.singletonMap("found", false);
        }

        Map<String, Object> result = new HashMap<>();
        result.put("found", true);
        result.put("txId", info.txId);
        result.put("recoveryAttempts", info.recoveryAttempts);
        result.put("lastRecoveryTime", info.lastRecoveryTime);
        result.put("nextRecoveryTime", info.nextRecoveryTime);
        result.put("recoveryState", info.recoveryState);
        result.put("errorMessage", info.errorMessage);
        result.put("isRecovering", recoveringTransactions.contains(txId));

        return result;
    }

    /* =================== 内部类 =================== */

    /**
     * 事务状态信息（从数据库加载）
     */
    private static class TransactionState {
        String txId;
        String globalState;
        Map<String, String> branchStates; // branchId -> state
        long createTime;
        long timeout;
        String businessType;
        String initiator;

        Map<String,Object> startParams;
    }

    /**
     * 事务恢复信息
     */
    public static class TransactionRecoveryInfo {
        String txId;
        int recoveryAttempts = 0;
        long lastRecoveryTime;
        long nextRecoveryTime;
        String recoveryState; // PENDING, PROCESSING, COMPLETED, FAILED
        String errorMessage;
    }
}
