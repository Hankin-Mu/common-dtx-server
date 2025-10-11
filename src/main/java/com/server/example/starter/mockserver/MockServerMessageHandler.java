package com.server.example.starter.mockserver;

import com.alipay.dtx.common.constants.BusinessActivityState;
import com.alipay.dtx.common.constants.Constants;
import com.alipay.dtx.common.constants.ResourceType;
import com.alipay.dtx.common.log.LoggerUtil;
import com.alipay.dtx.common.log.LoggerUtil.Log;
import com.alipay.dtx.common.util.UUIDGenUtil;
import com.alipay.dtx.rpc.conn.ConnectionHolder;
import com.alipay.dtx.rpc.handler.ServerMessageHandler;
import com.alipay.dtx.rpc.message.Message;
import com.alipay.dtx.rpc.message.request.*;
import com.alipay.dtx.rpc.message.response.*;
import com.alipay.dtx.rpc.message.server.request.BranchCommitRequest;
import com.alipay.dtx.rpc.message.server.request.BranchRolbackRequest;
import com.alipay.dtx.rpc.server.impl.RpcServer;
import com.alipay.dtx.tools.collections.ArrayHashMap;
import com.alipay.remoting.Connection;

import java.util.*;
import java.util.Map.Entry;
import java.util.concurrent.ConcurrentHashMap;

public class MockServerMessageHandler implements ServerMessageHandler {
	
	protected static Log logger = LoggerUtil.DTX_RPC_SERVER;

	private RpcServer rpcServer;

	private Map<String, ActivityRequest> map1 = new ConcurrentHashMap<String, ActivityRequest>();

	private Map<String, ArrayHashMap<String, ActionRequest>> map3 = new ConcurrentHashMap<String, ArrayHashMap<String, ActionRequest>>();

	private ConcurrentHashMap<String, Connection>  connections = new ConcurrentHashMap<String, Connection>();

	@Override
	public Response handleMessage(String remoteIp, final Message request)  {
		//		return new Response(true);
		if(request == null){
			return new Response(false);
		}
		logger.info("receive:"+request);

		final String ip = remoteIp;

		if(request instanceof ClientConnectRequest){
			return new Response(true);
		}else if(request instanceof  ResourceRegisterMessage) {
			return new Response(true);
		}else if(request instanceof ActivityRequest){
			String txId = UUIDGenUtil.genActionId();
			ActivityCreateResponse re = new ActivityCreateResponse();
			re.setTxId(txId);
			((ActivityRequest) request).getContext().put("clientAddress", remoteIp);
			map1.put(txId, (ActivityRequest) request);
			return re;
		} else if(request instanceof ActionRequest ){
			String txId = ((ActionRequest)request).getTxId();
			ArrayHashMap<String, ActionRequest> tem = map3.get(txId);
			if(tem == null){
				tem = new ArrayHashMap<String, ActionRequest>();
			}
			tem.put(ip, (ActionRequest)request);
			map3.put(txId, tem);
			return new Response(true);
		}else if(request instanceof CommitRequest) {
			String txId = ((CommitRequest)request).getTxId();
			commit(txId);
			return new Response(true);
		}else if(request instanceof RollbackRequest){
			String txId = ((RollbackRequest)request).getTxId();
			rollback(txId);
			return new Response(true);
		}else if(request instanceof TxIdRuleRequest) {
			TxIdRuleResponse r = new TxIdRuleResponse();
			Map<String, List<String>> zoneDbRule = new HashMap<String, List<String>>();
			List<String> dbIds = new ArrayList<String>();
			dbIds.add("XXXXXXXXXX");
			zoneDbRule.put(((TxIdRuleRequest)request).getCurZone(), dbIds);
			r.setZoneDbRule(zoneDbRule);
			Map<String, String> zoneTagMap = new HashMap<String, String> ();
			zoneTagMap.put(((TxIdRuleRequest)request).getCurZone(), ((TxIdRuleRequest)request).getCurZone());
			r.setZoneTagMap(zoneTagMap);
			return r;
		}else if(request instanceof SyncStateRequest) {
			SyncStateRequest syncStateRequest = (SyncStateRequest) request;

			txStateMap.put(syncStateRequest.getTxId(), syncStateRequest.getState());

			SyncStateResponse ret = new SyncStateResponse(syncStateRequest.getTxId());
			ret.setInstanceId("xxx");
			return ret;
		}else if(request instanceof StateCheckRequest) {
			StateCheckRequest stateCheckRequest = (StateCheckRequest) request;

			StateCheckResponse response = new StateCheckResponse();
			response.setActionId(stateCheckRequest.getActionId());
			response.setTxId(stateCheckRequest.getTxId());
			response.setInstanceId("xxx");
			response.setState(txStateMap.get(stateCheckRequest.getTxId())==null?"I":txStateMap.get(stateCheckRequest.getTxId()));

			return response;
		}else if(request instanceof BatchRequest) {
			BatchRequest batchRequest = (BatchRequest) request;
			BatchResponse batchResponse = new BatchResponse();
			List<Response> responses = new ArrayList<Response>();
			for(Message m : batchRequest.getContents()) {
				if(m instanceof SyncStateRequest) {
					SyncStateRequest syncStateRequest = (SyncStateRequest) m;

					txStateMap.put(syncStateRequest.getTxId(), syncStateRequest.getState());
					SyncStateResponse ret = new SyncStateResponse(syncStateRequest.getTxId());
					ret.setInstanceId("xxx");
					responses.add(ret);
				}else if(m instanceof StateCheckRequest) {
					StateCheckRequest stateCheckRequest = (StateCheckRequest) m;

					StateCheckResponse response = new StateCheckResponse();
					response.setActionId(stateCheckRequest.getActionId());
					response.setTxId(stateCheckRequest.getTxId());
					response.setState(txStateMap.get(stateCheckRequest.getTxId())==null?"I":txStateMap.get(stateCheckRequest.getTxId()));
					response.setInstanceId("xxx");

					responses.add( response);
				}
			}
			batchResponse.setResponses(responses);
			return batchResponse;
		}else if (request instanceof ReportStateRequest) {

			ReportStateRequest reportStateRequest = (ReportStateRequest) request;
			ActivityRequest activityRequest = map1.get(reportStateRequest.getTxId());
			if(activityRequest != null){
				activityRequest.setState(reportStateRequest.getState());
			}
			return new Response(true);
		}
		return new Response(true);
		//
	}

	private void commit(String txId) {
		ArrayHashMap<String, ActionRequest> list223 = map3.get(txId);
		if(list223 != null) {
			for(final String ip234: list223.getKeySet()) {
				List<ActionRequest> list = list223.get(ip234);
				for(ActionRequest a : list){
					final BranchCommitRequest re = new BranchCommitRequest();
					re.setActionId(a.getActionId());
					re.setTxId(a.getTxId());
					re.setInstanceId(a.getInstanceId());
					re.setResourceId(a.getResourceId());
					re.setResourceType(a.getResourceType());
					re.setActionContext(a.getContext());
					re.setActivityContext(map1.get(txId).getContext());

					new Thread(new Runnable(){

						@Override
						public void run() {

							int i = 0;
							while(i++ < 5){
								try {
									Response ret = (Response) rpcServer.getServer().invokeSync(connections.get(ip234), re, 10000);
									if(ret.isSuccess()){
										break;
									}
									System.out.println("server2client:" + re + " @@@ " + ret);

								} catch (Exception e) {
									System.out.println("aa:" + e);
								}
								try {
									Thread.sleep(3000);
								} catch (InterruptedException e) {
									e.printStackTrace();
								}
							}
						}

					}).start();
				}
			}
		}
		map1.remove(txId);//提交成功删除主事务记录
	}

	private void rollback(String txId) {
		ArrayHashMap<String, ActionRequest> list223 = map3.get(txId);
		if(list223 != null){
			for(final String ip234: list223.getKeySet()){
				List<ActionRequest> list = list223.get(ip234);

				for(ActionRequest a : list){
					final BranchRolbackRequest re = new BranchRolbackRequest();
					re.setActionId(a.getActionId());
					re.setTxId(a.getTxId());
					re.setInstanceId(a.getInstanceId());
					re.setResourceId(a.getResourceId());
					re.setResourceType(a.getResourceType());
					re.setActionContext(a.getContext());
					re.setActivityContext(map1.get(txId).getContext());

					new Thread(new Runnable(){

						@Override
						public void run() {

							int i = 0;
							while(i ++ < 5){
								try {
									Response ret = (Response) rpcServer.getServer().invokeSync(connections.get(ip234), re, 10000);
									if(ret.isSuccess()){
										break;
									}
									//										logger.info("server2client:" + re + " @@@ " + ret);
								} catch (Exception e) {
									System.out.println("aa:" + e);
								}
								try {
									Thread.sleep(3000);
								} catch (InterruptedException e) {
									e.printStackTrace();
								}
							}
						}
					}).start();
				}
			}
		}
		map1.remove(txId);//回滚成功删除主事务记录
	}

	private static Map<String, String> txStateMap = new ConcurrentHashMap<String, String>();


	public void startRecovery(){
		new Thread(new Runnable() {
			@Override
			public void run() {
				while (true){
					try {
						Thread.sleep(1000);

						Iterator<Entry<String, ActivityRequest>> it = map1.entrySet().iterator();
						while (it.hasNext()) {
							Entry<String, ActivityRequest> entry = it.next();
							String txId = entry.getKey();
							ActivityRequest activityRequest = entry.getValue();
							Long startTime = (Long) activityRequest.getContext().get("start-time");
							if(startTime != null && System.currentTimeMillis() - startTime > (activityRequest.getTimeout() * 1000)){//is timed out
								recoverySingleActivity(txId, activityRequest);
							}
						}

					} catch (Exception e) {
						logger.error(e);
					}

				}
			}
		}).start();

	}

	private void recoverySingleActivity(String txId, ActivityRequest activityRequest) {
		boolean isCommit;
		if (BusinessActivityState.COMMIT.getSCode().equals(activityRequest.getState())) {
			isCommit = true;
		} else if(BusinessActivityState.INIT.getSCode().equals(activityRequest.getState())) {
			isCommit = false;
		} else if (((BusinessActivityState.SUCCESS.getSCode().equals(activityRequest.getState()))
				|| BusinessActivityState.ABORT.getSCode().equals(activityRequest.getState()))) {
			logger.info("distribute transaction already reached final state, ignore, txId:" + txId);
			return;
		} else {
			logger.error("transaction state is not right, ignore, txId:" + txId);
			return;
		}

		if(isSagaStateMachineActivity(activityRequest.getContext())){
			recoverySagaStateMachine(txId, isCommit, activityRequest.getContext());
		}
		else {
			if(isCommit){
				commit(txId);
			}
			else {
				rollback(txId);
			}
		}
	}

	private void recoverySagaStateMachine(String txId, boolean isCommit, Map<String, Object> context){
		if (isRecoverStrategyForward(context)) {
			isCommit = true;
		}
		try {
			Object request;
			if (isCommit) {
				BranchCommitRequest branchCommitRequest = new BranchCommitRequest();
				branchCommitRequest.setTxId(txId);
				branchCommitRequest.setResourceType(ResourceType.SAGA.getCode());
				branchCommitRequest.setActivityContext(context);
				branchCommitRequest.setActionContext(context);

				request = branchCommitRequest;
			} else {
				BranchRolbackRequest branchRolbackRequest = new BranchRolbackRequest();
				branchRolbackRequest.setTxId(txId);
				branchRolbackRequest.setResourceType(ResourceType.SAGA.getCode());
				branchRolbackRequest.setActivityContext(context);
				branchRolbackRequest.setActionContext(context);

				request = branchRolbackRequest;
			}
			Response response =  (Response) rpcServer.getServer().invokeSync(connections.get(context.get("clientAddress")), request, 10000);
			if(response != null && response.isSuccess()){
				map1.remove(txId);//处理成功删除主事务记录
			}
		} catch (Exception e) {
			logger.error("recovery saga statemachine error.", e);
		}
	}

	private boolean isSagaStateMachineActivity(Map<String, Object> context) {
		if (context != null
				&& context.get(Constants.CONTEXT_KEY_RESOURCE_TYPE) != null
				&& ResourceType.SAGA.getCode() == (Integer) context
				.get(Constants.CONTEXT_KEY_RESOURCE_TYPE)) {
			return true;
		}
		return false;
	}

	private boolean isRecoverStrategyForward(Map<String, Object> context) {
		String recoverStrategy = (String) context.get(Constants.CONTEXT_KEY_RECOVER_STRATEGY);
		if (Constants.RECOVER_STRATEGY_FORWARD.equalsIgnoreCase(recoverStrategy)) {
			return true;
		}
		return false;
	}

	@Override
	public boolean onConnected(String remoteAddr, ConnectionHolder conn) {
		connections.put(remoteAddr, (Connection) conn.getConnection());
		return true;
	}

	@Override
	public boolean onDisConnected(String remoteAddr, ConnectionHolder conn) {
		// TODO Auto-generated method stub
		return true;
	}

	public void setRpcServer(RpcServer rpcServer) {
		this.rpcServer = rpcServer;
	}
	
}
