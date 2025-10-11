package com.server.example.starter.temp;

import com.alipay.dtx.rpc.conn.ConnectionHolder;
import com.alipay.dtx.rpc.handler.ServerMessageHandler;
import com.alipay.dtx.rpc.message.Message;
import com.alipay.dtx.rpc.message.request.*;
import com.alipay.dtx.rpc.message.response.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * @author muhai
 * @version 1.3
 * @Class: SagaServerMessageHandler
 * @description: Saga服务器消息处理器，负责处理客户端消息
 * @date 2025/9/4
 */
public class SagaServerMessageHandler implements ServerMessageHandler {

    private static final Logger logger = LoggerFactory.getLogger(SagaServerMessageHandler.class);

    private SagaTransactionExecutor transactionExecutor;

    /** txId -> state */
    private static final Map<String, String> txStateMap = new ConcurrentHashMap<>();

    @Override
    public Response handleMessage(String remoteIp, final Message request) {
        if (request == null) {
            return new Response(false);
        }

        logger.info("receive from {} : {}", remoteIp, request);

        if (request instanceof ClientConnectRequest) {
            return new Response(true);
        } else if (request instanceof ResourceRegisterMessage) {
            return new Response(true);
        } else if (request instanceof ActivityRequest) {
            return handleActivityRequest(remoteIp, (ActivityRequest) request);
        } else if (request instanceof ActionRequest) {
            return handleActionRequest(remoteIp, (ActionRequest) request);
        } else if (request instanceof CommitRequest) {
            return handleCommitRequest((CommitRequest) request);
        } else if (request instanceof RollbackRequest) {
            return handleRollbackRequest((RollbackRequest) request);
        } else if (request instanceof TxIdRuleRequest) {
            return handleTxIdRuleRequest((TxIdRuleRequest) request);
        } else if (request instanceof SyncStateRequest) {
            return handleSyncStateRequest((SyncStateRequest) request);
        } else if (request instanceof StateCheckRequest) {
            return handleStateCheckRequest((StateCheckRequest) request);
        } else if (request instanceof BatchRequest) {
            return handleBatchRequest((BatchRequest) request);
        } else if (request instanceof ReportStateRequest) {
            return handleReportStateRequest((ReportStateRequest) request);
        }

        // 未识别类型，返回失败，便于调用方感知
        Response unknown = new Response(false);
        unknown.setResponseMsg("Unsupported message: " + request.getClass().getName());
        return unknown;
    }

    private Response handleActivityRequest(String remoteIp, ActivityRequest ar) {
        String txId = transactionExecutor.createActivity(remoteIp, ar);
        ActivityCreateResponse resp = new ActivityCreateResponse();
        resp.setTxId(txId);
        return resp;
    }

    private Response handleActionRequest(String remoteIp, ActionRequest act) {
        transactionExecutor.registerAction(remoteIp, act);
        return new Response(true);
    }

    private Response handleCommitRequest(CommitRequest request) {
        transactionExecutor.commitAsync(request.getTxId());
        return new Response(true);
    }

    private Response handleRollbackRequest(RollbackRequest request) {
        transactionExecutor.rollbackAsync(request.getTxId());
        return new Response(true);
    }

    private Response handleTxIdRuleRequest(TxIdRuleRequest rr) {
        TxIdRuleResponse r = new TxIdRuleResponse();
        Map<String, List<String>> zoneDbRule = new HashMap<>();
        zoneDbRule.put(rr.getCurZone(), Collections.singletonList("XXXXXXXXXX"));
        r.setZoneDbRule(zoneDbRule);

        Map<String, String> zoneTagMap = new HashMap<>();
        zoneTagMap.put(rr.getCurZone(), rr.getCurZone());
        r.setZoneTagMap(zoneTagMap);
        return r;
    }

    private Response handleSyncStateRequest(SyncStateRequest sr) {
        txStateMap.put(sr.getTxId(), sr.getState());
        SyncStateResponse ret = new SyncStateResponse(sr.getTxId());
        ret.setInstanceId("xxx");
        return ret;
    }

    private Response handleStateCheckRequest(StateCheckRequest sc) {
        StateCheckResponse resp = new StateCheckResponse();
        resp.setActionId(sc.getActionId());
        resp.setTxId(sc.getTxId());
        resp.setInstanceId("xxx");
        resp.setState(txStateMap.getOrDefault(sc.getTxId(), "I"));
        return resp;
    }

    private Response handleBatchRequest(BatchRequest br) {
        BatchResponse brsp = new BatchResponse();
        List<Response> rsps = new ArrayList<>(br.getContents().size());
        for (Message m : br.getContents()) {
            if (m instanceof SyncStateRequest) {
                SyncStateRequest sr = (SyncStateRequest) m;
                txStateMap.put(sr.getTxId(), sr.getState());
                SyncStateResponse ret = new SyncStateResponse(sr.getTxId());
                ret.setInstanceId("xxx");
                rsps.add(ret);
            } else if (m instanceof StateCheckRequest) {
                StateCheckRequest sc = (StateCheckRequest) m;
                StateCheckResponse resp = new StateCheckResponse();
                resp.setActionId(sc.getActionId());
                resp.setTxId(sc.getTxId());
                resp.setState(txStateMap.getOrDefault(sc.getTxId(), "I"));
                resp.setInstanceId("xxx");
                rsps.add(resp);
            } else {
                rsps.add(new Response(false));
            }
        }
        brsp.setResponses(rsps);
        return brsp;
    }

    private Response handleReportStateRequest(ReportStateRequest rs) {
        transactionExecutor.updateActivityState(rs.getTxId(), rs.getState());
        return new Response(true);
    }

    /* =================== 连接生命周期 =================== */

    @Override
    public boolean onConnected(String remoteAddr, ConnectionHolder conn) {
        transactionExecutor.addConnection(remoteAddr, conn);
        logger.info("connected: {}, conn={}", remoteAddr, conn);
        return true;
    }

    @Override
    public boolean onDisConnected(String remoteAddr, ConnectionHolder conn) {
        transactionExecutor.removeConnection(remoteAddr);
        logger.info("disconnected: {}, conn={}", remoteAddr, conn);
        return true;
    }

    /* =================== 依赖注入 =================== */

    public Map<String, Object> getStats() {
        return transactionExecutor != null ? transactionExecutor.getStats() : Collections.emptyMap();
    }

    public void setTransactionExecutor(SagaTransactionExecutor transactionExecutor) {
        this.transactionExecutor = transactionExecutor;
    }

    public Map<String, Object> getTransactionStatus(String txId) {
        return transactionExecutor != null ? transactionExecutor.getTransactionStatus(txId) : Collections.emptyMap();
    }
}