package com.server.example.starter.temp;

import com.alipay.dtx.common.util.UUIDGenUtil;
import com.alipay.dtx.rpc.conn.ConnectionHolder;
import com.alipay.dtx.rpc.message.request.ActionRequest;
import com.alipay.dtx.rpc.message.request.ActivityRequest;
import com.alipay.dtx.rpc.message.response.Response;
import com.alipay.dtx.rpc.message.server.request.BranchCommitRequest;
import com.alipay.dtx.rpc.message.server.request.BranchRolbackRequest;
import com.alipay.dtx.rpc.server.impl.RpcServer;
import com.alipay.dtx.tools.collections.ArrayHashMap;
import com.alipay.remoting.Connection;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.*;
import java.util.Map.Entry;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;

/**
 * @Class: SagaTransactionExecutor
 * @description: Saga事务执行器，负责事务的执行、重试和恢复
 */
public class SagaTransactionExecutor {

    private static final Logger logger = LoggerFactory.getLogger(SagaTransactionExecutor.class);

    private RpcServer rpcServer;

    /** txId -> ActivityRequest */
    private final Map<String, ActivityRequest> activities = new ConcurrentHashMap<>();

    /** txId -> (remoteAddr -> List<ActionRequest>) */
    private final Map<String, ArrayHashMap<String, ActionRequest>> actionsByTx = new ConcurrentHashMap<>();

    /** remoteAddr(ip:port) -> Connection */
    private final ConcurrentHashMap<String, Connection> connections = new ConcurrentHashMap<>();

    /** 事务执行跟踪器: txId -> TransactionExecution */
    private final Map<String, TransactionExecution> executionTracker = new ConcurrentHashMap<>();

    /** 分支 key 分隔符（避免与 actionId 中的 # 冲突） */
    private static final String BRANCH_KEY_SEP = "::";

    /** 分支执行状态 */
    public enum BranchExecutionStatus {
        PENDING, SUCCESS, FAILED, RETRYING, COMPENSATING
    }

    /** 事务执行状态跟踪 */
    public static class TransactionExecution {
        String txId;
        Map<String, BranchExecutionStatus> branchStatus = new ConcurrentHashMap<>();
        boolean isCommit; // true=commit, false=rollback
        long createTime;
        int retryCount;
        long lastRetryTime;
        // 避免重复 schedule 同一事务的重试
        volatile boolean retryScheduled = false;
    }

    /**
     * 分支提交/回滚执行线程池（限流+可复用）
     * 用于执行实际的分支调用。
     */
    private final ExecutorService branchExecPool = new ThreadPoolExecutor(
            Math.max(8, Runtime.getRuntime().availableProcessors()),
            Math.max(20, Runtime.getRuntime().availableProcessors() * 2),
            60, TimeUnit.SECONDS,
            new LinkedBlockingQueue<>(1024),
            r -> {
                Thread t = new Thread(r, "dtx-branch-exec");
                t.setDaemon(true);
                return t;
            },
            new ThreadPoolExecutor.CallerRunsPolicy()
    );

    /**
     * 调度器：用于延时重试/指数退避等调度任务。
     */
    private final ScheduledExecutorService scheduler = Executors.newScheduledThreadPool(
            Math.max(2, Runtime.getRuntime().availableProcessors() / 2),
            r -> {
                Thread t = new Thread(r, "dtx-retry-scheduler");
                t.setDaemon(true);
                return t;
            }
    );

    /** 监控统计 */
    private final AtomicLong totalTransactions = new AtomicLong(0);
    private final AtomicLong successfulTransactions = new AtomicLong(0);
    private final AtomicLong failedTransactions = new AtomicLong(0);
    private final AtomicLong retriedTransactions = new AtomicLong(0);

    /* =================== 事务管理方法 =================== */

    public String createActivity(String remoteIp, ActivityRequest ar) {
        String txId = UUIDGenUtil.genActionId();
        String clientKey = normalizeClientAddress(remoteIp);
        Map<String, Object> ctx = ar.getContext();
        if (ctx == null) {
            ctx = new HashMap<>();
            ar.setContext(ctx);
        }
        ctx.put("clientAddress", clientKey);
        ctx.putIfAbsent("start-time", System.currentTimeMillis());

        activities.put(txId, ar);
        totalTransactions.incrementAndGet();
        return txId;
    }

    public void registerAction(String remoteIp, ActionRequest act) {
        String txId = act.getTxId();
        String clientKey = normalizeClientAddress(remoteIp);

        ArrayHashMap<String, ActionRequest> map =
                actionsByTx.computeIfAbsent(txId, k -> new ArrayHashMap<>());
        synchronized (map) {
            map.put(clientKey, act);
        }
    }

    public void updateActivityState(String txId, String state) {
        ActivityRequest ar = activities.get(txId);
        if (ar != null) {
            ar.setState(state);
        }
    }

    public void commitAsync(String txId) {
        commitAsyncAndFinalize(txId);
    }

    public void rollbackAsync(String txId) {
        rollbackAsyncAndFinalize(txId);
    }

    /* =================== 连接管理 =================== */

    public void addConnection(String remoteAddr, ConnectionHolder conn) {
        connections.put(remoteAddr, (Connection) conn.getConnection());
    }

    public void removeConnection(String remoteAddr) {
        connections.remove(remoteAddr);
    }

    /* =================== 核心执行逻辑 =================== */

    /** 提交：所有分支成功才清理主事务 */
    private void commitAsyncAndFinalize(String txId) {
        ArrayHashMap<String, ActionRequest> ip2Actions = actionsByTx.get(txId);
        ActivityRequest activity = activities.get(txId);
        if (ip2Actions == null || activity == null) {
            logger.warn("commit skip, txId {} not found. actions={} activity={}", txId, ip2Actions != null, activity != null);
            cleanup(txId);
            return;
        }

        int total = 0;
        for (String k : ip2Actions.getKeySet()) {
            total += ip2Actions.get(k).size();
        }
        if (total == 0) {
            cleanup(txId);
            return;
        }

        // 初始化执行跟踪
        TransactionExecution execution = new TransactionExecution();
        execution.txId = txId;
        execution.isCommit = true;
        execution.createTime = System.currentTimeMillis();
        executionTracker.put(txId, execution);

        final Map<String, Object> actx = safeCopy(activity.getContext());

        // 记录所有分支键
        List<String> branchKeys = new ArrayList<>();
        for (String remote : ip2Actions.getKeySet()) {
            List<ActionRequest> actions = ip2Actions.get(remote);
            for (int i = 0; i < actions.size(); i++) {
                String branchKey = remote + BRANCH_KEY_SEP + actions.get(i).getActionId();
                branchKeys.add(branchKey);
                execution.branchStatus.put(branchKey, BranchExecutionStatus.PENDING);
            }
        }

        CountDownLatch firstAttemptLatch = new CountDownLatch(branchKeys.size());

        // 第一轮尝试
        for (String remote : ip2Actions.getKeySet()) {
            final List<ActionRequest> list = ip2Actions.get(remote);
            for (final ActionRequest a : list) {
                final String branchKey = remote + BRANCH_KEY_SEP + a.getActionId();

                branchExecPool.submit(() -> {
                    try {
                        BranchCommitRequest req = new BranchCommitRequest();
                        req.setActionId(a.getActionId());
                        req.setTxId(a.getTxId());
                        req.setInstanceId(a.getInstanceId());
                        req.setResourceId(a.getResourceId());
                        req.setResourceType(a.getResourceType());
                        req.setActionContext(safeCopy(a.getContext()));
                        req.setActivityContext(actx);

                        boolean success = invokeWithRetry(remote, req, 3, 1000);

                        execution.branchStatus.put(branchKey,
                                success ? BranchExecutionStatus.SUCCESS : BranchExecutionStatus.FAILED);

                    } catch (Throwable t) {
                        logger.error("commit branch error, txId={}, actionId={}", a.getTxId(), a.getActionId(), t);
                        execution.branchStatus.put(branchKey, BranchExecutionStatus.FAILED);
                    } finally {
                        firstAttemptLatch.countDown();
                    }
                });
            }
        }

        // 启动最终一致性保障
        branchExecPool.submit(() -> {
            try {
                firstAttemptLatch.await(10, TimeUnit.SECONDS);

                // 检查执行结果
                if (allBranchesSuccess(execution)) {
                    logger.info("All branches committed successfully, txId={}", txId);
                    successfulTransactions.incrementAndGet();
                    cleanup(txId);
                    executionTracker.remove(txId);
                } else {
                    logger.warn("Some branches failed, starting recovery process, txId={}", txId);
                    startRecoveryProcess(execution, ip2Actions, actx);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
    }

    /** 回滚：所有分支成功才清理主事务 */
    private void rollbackAsyncAndFinalize(String txId) {
        ArrayHashMap<String, ActionRequest> ip2Actions = actionsByTx.get(txId);
        ActivityRequest activity = activities.get(txId);
        if (ip2Actions == null || activity == null) {
            logger.warn("rollback skip, txId {} not found. actions={} activity={}", txId, ip2Actions != null, activity != null);
            cleanup(txId);
            return;
        }

        int total = 0;
        for (String k : ip2Actions.getKeySet()) {
            total += ip2Actions.get(k).size();
        }
        if (total == 0) {
            cleanup(txId);
            return;
        }

        // 初始化执行跟踪
        TransactionExecution execution = new TransactionExecution();
        execution.txId = txId;
        execution.isCommit = false;
        execution.createTime = System.currentTimeMillis();
        executionTracker.put(txId, execution);

        final Map<String, Object> actx = safeCopy(activity.getContext());

        // 记录所有分支键
        List<String> branchKeys = new ArrayList<>();
        for (String remote : ip2Actions.getKeySet()) {
            List<ActionRequest> actions = ip2Actions.get(remote);
            for (int i = 0; i < actions.size(); i++) {
                String branchKey = remote + BRANCH_KEY_SEP + actions.get(i).getActionId();
                branchKeys.add(branchKey);
                execution.branchStatus.put(branchKey, BranchExecutionStatus.PENDING);
            }
        }

        CountDownLatch firstAttemptLatch = new CountDownLatch(branchKeys.size());

        for (final String remote : ip2Actions.getKeySet()) {
            final List<ActionRequest> list = ip2Actions.get(remote);
            for (final ActionRequest a : list) {
                final String branchKey = remote + BRANCH_KEY_SEP + a.getActionId();

                branchExecPool.submit(() -> {
                    try {
                        BranchRolbackRequest req = new BranchRolbackRequest();
                        req.setActionId(a.getActionId());
                        req.setTxId(a.getTxId());
                        req.setInstanceId(a.getInstanceId());
                        req.setResourceId(a.getResourceId());
                        req.setResourceType(a.getResourceType());
                        req.setActionContext(safeCopy(a.getContext()));
                        req.setActivityContext(actx);

                        boolean success = invokeWithRetry(remote, req, 3, 1000);

                        execution.branchStatus.put(branchKey,
                                success ? BranchExecutionStatus.SUCCESS : BranchExecutionStatus.FAILED);

                    } catch (Throwable t) {
                        logger.error("rollback branch error, txId={}, actionId={}", a.getTxId(), a.getActionId(), t);
                        execution.branchStatus.put(branchKey, BranchExecutionStatus.FAILED);
                    } finally {
                        firstAttemptLatch.countDown();
                    }
                });
            }
        }

        // 启动最终一致性保障
        branchExecPool.submit(() -> {
            try {
                firstAttemptLatch.await(30, TimeUnit.SECONDS);

                // 检查执行结果
                if (allBranchesSuccess(execution)) {
                    logger.info("All branches rolled back successfully, txId={}", txId);
                    successfulTransactions.incrementAndGet();
                    cleanup(txId);
                    executionTracker.remove(txId);
                } else {
                    logger.warn("Some branches failed, starting recovery process, txId={}", txId);
                    startRecoveryProcess(execution, ip2Actions, actx);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
    }

    /** 启动恢复进程（事务级去重：避免并发重复调度） */
    public void startRecoveryProcess(TransactionExecution execution,
                                     ArrayHashMap<String, ActionRequest> ip2Actions,
                                     Map<String, Object> activityContext) {
        // 保证同一事务不会被并发多次 schedule
        synchronized (execution) {
            if (execution.retryScheduled) {
                logger.debug("retry already scheduled for txId={}", execution.txId);
                return;
            }
            execution.retryScheduled = true;
        }

        execution.retryCount++;
        execution.lastRetryTime = System.currentTimeMillis();
        retriedTransactions.incrementAndGet();

        // 最大重试次数检查
        if (execution.retryCount > 10) {
            logger.error("Max retry count exceeded, manual intervention required, txId={}", execution.txId);
            failedTransactions.incrementAndGet();
            // 这里可以发送告警、记录到数据库等
            execution.retryScheduled = false;
            return;
        }

        // 计算下次重试延迟（指数退避）
        long delayMs = calculateRetryDelay(execution.retryCount);

        scheduler.schedule(() -> {
            try {
                // 标记为未调度，允许下一次被调度（如果需要）
                execution.retryScheduled = false;
                retryFailedBranches(execution, ip2Actions, activityContext);
            } catch (Throwable t) {
                logger.error("scheduled retry job failed for txId={}", execution.txId, t);
                execution.retryScheduled = false;
            }
        }, delayMs, TimeUnit.MILLISECONDS);
    }

    /** 重试失败的分支 */
    private void retryFailedBranches(TransactionExecution execution,
                                     ArrayHashMap<String, ActionRequest> ip2Actions,
                                     Map<String, Object> activityContext) {
        boolean anyRetrySubmitted = false;
        for (Map.Entry<String, BranchExecutionStatus> entry : execution.branchStatus.entrySet()) {
            if (entry.getValue() == BranchExecutionStatus.FAILED) {
                String[] parts = entry.getKey().split(BRANCH_KEY_SEP, 2);
                String remote = parts[0];
                String actionId = parts.length > 1 ? parts[1] : "";

                // 查找对应的ActionRequest
                ActionRequest action = findActionRequest(ip2Actions, remote, actionId);
                if (action != null) {
                    execution.branchStatus.put(entry.getKey(), BranchExecutionStatus.RETRYING);

                    anyRetrySubmitted = true;
                    branchExecPool.submit(() -> {
                        try {
                            boolean success;
                            if (execution.isCommit) {
                                BranchCommitRequest req = new BranchCommitRequest();
                                req.setActionId(action.getActionId());
                                req.setTxId(action.getTxId());
                                req.setInstanceId(action.getInstanceId());
                                req.setResourceId(action.getResourceId());
                                req.setResourceType(action.getResourceType());
                                req.setActionContext(safeCopy(action.getContext()));
                                req.setActivityContext(activityContext);
                                success = invokeWithRetry(remote, req, 5, 2000);
                            } else {
                                BranchRolbackRequest req = new BranchRolbackRequest();
                                req.setActionId(action.getActionId());
                                req.setTxId(action.getTxId());
                                req.setInstanceId(action.getInstanceId());
                                req.setResourceId(action.getResourceId());
                                req.setResourceType(action.getResourceType());
                                req.setActionContext(safeCopy(action.getContext()));
                                req.setActivityContext(activityContext);
                                success = invokeWithRetry(remote, req, 5, 2000);
                            }

                            execution.branchStatus.put(entry.getKey(),
                                    success ? BranchExecutionStatus.SUCCESS : BranchExecutionStatus.FAILED);

                            // 检查是否所有分支都完成了
                            if (allBranchesSuccess(execution)) {
                                logger.info("Recovery successful, all branches completed, txId={}", execution.txId);
                                successfulTransactions.incrementAndGet();
                                cleanup(execution.txId);
                                executionTracker.remove(execution.txId);
                            }
                        } catch (Throwable t) {
                            logger.error("Retry failed for branch {}, txId={}", entry.getKey(), execution.txId, t);
                            execution.branchStatus.put(entry.getKey(), BranchExecutionStatus.FAILED);
                        }
                    });
                } else {
                    logger.warn("action request not found for branchKey={} txId={}", entry.getKey(), execution.txId);
                }
            }
        }

        // 如果还有失败分支并且本次已提交过所有重试任务，继续 schedule 下次重试
        if (!allBranchesSuccess(execution) && anyRetrySubmitted) {
            // 释放 retryScheduled 标记并 schedule 下一轮
            startRecoveryProcess(execution, ip2Actions, activityContext);
        }
    }

    /* =================== 工具方法 =================== */

    /** 归一化客户端地址做为连接 key（优先 ip:port）*/
    private String normalizeClientAddress(String remote) {
        if (remote == null) return "unknown";
        for (String key : connections.keySet()) {
            if (key.startsWith(remote)) {
                return key;
            }
        }
        return remote;
    }

    /** 计算重试延迟（指数退避算法） */
    private long calculateRetryDelay(int retryCount) {
        long baseDelay = 1000; // 1秒基础延迟
        long maxDelay = 60000; // 最大60秒
        long delay = baseDelay * (long) Math.pow(2, Math.max(0, retryCount - 1));
        return Math.min(delay, maxDelay) + (long) (Math.random() * 1000); // 添加随机性避免惊群
    }

    /** 检查所有分支是否成功 */
    private boolean allBranchesSuccess(TransactionExecution execution) {
        return execution.branchStatus.values().stream()
                .allMatch(status -> status == BranchExecutionStatus.SUCCESS);
    }

    /** 检查所有分支是否已完成（成功或失败） */
    private boolean allBranchesFinalized(TransactionExecution execution) {
        return execution.branchStatus.values().stream()
                .noneMatch(status -> status == BranchExecutionStatus.PENDING ||
                        status == BranchExecutionStatus.RETRYING);
    }

    /** 查找ActionRequest */
    private ActionRequest findActionRequest(ArrayHashMap<String, ActionRequest> ip2Actions,
                                            String remote, String actionId) {
        List<ActionRequest> actions = ip2Actions.get(remote);
        if (actions == null) return null;

        for (ActionRequest action : actions) {
            if (Objects.equals(action.getActionId(), actionId)) {
                return action;
            }
        }
        return null;
    }

    /** 同步调用带重试 */
    private boolean invokeWithRetry(String remoteKey, Object req, int maxAttempts, long sleepMs) {
        for (int i = 1; i <= maxAttempts; i++) {
            try {
                Connection conn = connections.get(remoteKey);
                if (conn == null) {
                    logger.warn("connection not found for {}", remoteKey);
                    return false;
                }
                Response ret = (Response) rpcServer.getServer().invokeSync(conn, req, 10000);
                if (ret != null && ret.isSuccess()) {
                    return true;
                }
                logger.warn("invoke fail[{}]/{} to {} : req={}, resp={}", i, maxAttempts, remoteKey, req, ret);
            } catch (Throwable e) {
                logger.warn("invoke exception[{}]/{} to {} : {}", i, maxAttempts, remoteKey, e.toString());
            }
            try {
                Thread.sleep(sleepMs);
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
        return false;
    }

    /** 清理一个事务的所有内存痕迹 */
    private void cleanup(String txId) {
        actionsByTx.remove(txId);
        activities.remove(txId);
        logger.info("cleanup txId {}", txId);
    }

    /** 防御性浅拷贝，避免上下文被并发修改 */
    @SuppressWarnings("unchecked")
    public Map<String, Object> safeCopy(Map<String, Object> ctx) {
        return (ctx == null) ? new HashMap<>() : new HashMap<>(ctx);
    }

    /* =================== 监控和统计 =================== */

    /**
     * 获取服务器统计信息
     */
    public Map<String, Object> getStats() {
        Map<String, Object> stats = new HashMap<>();
        stats.put("totalTransactions", totalTransactions.get());
        stats.put("successfulTransactions", successfulTransactions.get());
        stats.put("failedTransactions", failedTransactions.get());
        stats.put("retriedTransactions", retriedTransactions.get());
        stats.put("activeConnections", connections.size());
        stats.put("activeTransactions", activities.size());
        stats.put("pendingActions", actionsByTx.size());
        stats.put("trackedExecutions", executionTracker.size());
        return stats;
    }

    /**
     * 获取指定事务的执行状态
     */
    public Map<String, Object> getTransactionStatus(String txId) {
        Map<String, Object> status = new HashMap<>();

        // 基础信息
        status.put("txId", txId);
        status.put("activityExists", activities.containsKey(txId));
        status.put("actionsExist", actionsByTx.containsKey(txId));

        // 执行跟踪信息
        TransactionExecution execution = executionTracker.get(txId);
        if (execution != null) {
            status.put("executionTracked", true);
            status.put("isCommit", execution.isCommit);
            status.put("retryCount", execution.retryCount);
            status.put("createTime", execution.createTime);
            status.put("lastRetryTime", execution.lastRetryTime);

            Map<String, String> branchStatus = new HashMap<>();
            for (Entry<String, BranchExecutionStatus> entry : execution.branchStatus.entrySet()) {
                branchStatus.put(entry.getKey(), entry.getValue().name());
            }
            status.put("branchStatus", branchStatus);
        } else {
            status.put("executionTracked", false);
        }

        return status;
    }

    /* =================== 依赖注入 =================== */

    public void setRpcServer(RpcServer rpcServer) {
        this.rpcServer = rpcServer;
    }
}