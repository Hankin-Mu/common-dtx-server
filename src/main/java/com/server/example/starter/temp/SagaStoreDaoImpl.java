package com.server.example.starter.temp;

import io.seata.saga.engine.store.db.AbstractStore;
import io.seata.saga.statelang.domain.*;
import io.seata.saga.statelang.domain.impl.StateInstanceImpl;
import io.seata.saga.statelang.domain.impl.StateMachineImpl;
import io.seata.saga.statelang.domain.impl.StateMachineInstanceImpl;
import org.springframework.util.StringUtils;

import javax.sql.DataSource;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Date;
import java.util.List;

/**
 * @author muhai
 * @version 1.0
 * @Class: SagaStoreDaoImpl
 * @description: TODO
 * @date 2025/9/9 21:53
 */
public class SagaStoreDaoImpl extends AbstractStore {

    private static final String ACTIVITY_RUNNING_SQL = "SELECT id,machine_id,tenant_id,parent_id,business_key,gmt_started,gmt_end,status," +
            "compensation_status,is_running,gmt_updated,start_params,end_params,excep FROM dtx_state_machine_inst WHERE is_running = 1 AND gmt_started < ?";
    private static final String ACTION_RUNNING_SQLT = "SELECT id,machine_inst_id,name,type,business_key,status,gmt_started,gmt_end,service_name,service_method,service_type," +
            "is_for_update,state_id_compensated_for,state_id_retried_for,input_params,output_params,excep FROM dtx_state_inst WHERE status IN ('RU','FA') AND gmt_started < ?";
    private static final String ACTIVITY_SQL = "SELECT id,machine_id,tenant_id,parent_id,business_key,gmt_started,gmt_end,status," +
            "compensation_status,is_running,gmt_updated,start_params,end_params,excep FROM dtx_state_machine_inst WHERE id = ?";
    private static final String EXCP_SQL = "SELECT id,machine_inst_id,name,type,business_key,status,gmt_started,gmt_end,service_name,service_method,service_type," +
            "is_for_update,state_id_compensated_for,state_id_retried_for,input_params,output_params,excep FROM dtx_state_inst WHERE machine_inst_id = ?";
    private static final String EXCEP_ACTIVITY_SQL = "SELECT id,machine_id,tenant_id,parent_id,business_key,gmt_started,gmt_end,status," +
            "compensation_status,is_running,gmt_updated,start_params,end_params,excep " +
            "FROM dtx_state_machine_inst WHERE status != 'SU' AND compensation_status != 'SU' AND gmt_started < ?";


    private static final String STATE_DEF_SQL = "SELECT id,name,tenant_id,app_name,type,comment_,ver,gmt_create,status,content,recover_strategy from dtx_state_machine_def where id = ?";

    private static final String ALL_STATE_DEF_SQL = "SELECT id,name,tenant_id,app_name,type,comment_,ver,gmt_create,status,content,recover_strategy from dtx_state_machine_def";

    public SagaStoreDaoImpl(DataSource dataSource) {
        super();
        super.setDataSource(dataSource);
    }

    public List<StateMachineInstance> queryActivityRunningList(long timeoutMilliseconds) {

        return this.selectList(ACTIVITY_RUNNING_SQL, new ResultSetToObject<StateMachineInstance>() {
            @Override
            public StateMachineInstanceImpl toObject(ResultSet resultSet) throws SQLException {
                StateMachineInstanceImpl stateMachineInstance = new StateMachineInstanceImpl();

                stateMachineInstance.setId(resultSet.getString("id"));
                stateMachineInstance.setMachineId(resultSet.getString("machine_id"));
                stateMachineInstance.setTenantId(resultSet.getString("tenant_id"));
                stateMachineInstance.setParentId(resultSet.getString("parent_id"));
                stateMachineInstance.setBusinessKey(resultSet.getString("business_key"));
                stateMachineInstance.setGmtStarted(resultSet.getTimestamp("gmt_started"));
                stateMachineInstance.setGmtEnd(resultSet.getTimestamp("gmt_end"));
                stateMachineInstance.setStatus(ExecutionStatus.valueOf(resultSet.getString("status")));

                String compensationStatusName = resultSet.getString("compensation_status");
                if (StringUtils.hasLength(compensationStatusName)) {
                    stateMachineInstance.setCompensationStatus(ExecutionStatus.valueOf(compensationStatusName));
                }
                stateMachineInstance.setRunning(resultSet.getBoolean("is_running"));
                stateMachineInstance.setGmtUpdated(resultSet.getTimestamp("gmt_updated"));

                if (resultSet.getMetaData().getColumnCount() > 11) {
                    stateMachineInstance.setSerializedStartParams(resultSet.getString("start_params"));
                    stateMachineInstance.setSerializedEndParams(resultSet.getString("end_params"));
                    stateMachineInstance.setSerializedException(resultSet.getBytes("excep"));
                }
                return stateMachineInstance;
            }
        }, new Date(timeoutMilliseconds));
    }

    public List<StateInstance> queryExcpStateInstance(long timeoutMilliseconds) {

        return this.selectList(ACTION_RUNNING_SQLT, new ResultSetToObject<StateInstance>() {
            @Override
            public StateInstance toObject(ResultSet resultSet) throws SQLException {
                StateInstanceImpl stateInstance = new StateInstanceImpl();

                stateInstance.setId(resultSet.getString("id"));
                stateInstance.setMachineInstanceId(resultSet.getString("machine_inst_id"));
                stateInstance.setName(resultSet.getString("name"));
                stateInstance.setType(resultSet.getString("type"));
                stateInstance.setBusinessKey(resultSet.getString("business_key"));
                stateInstance.setStatus(ExecutionStatus.valueOf(resultSet.getString("status")));
                stateInstance.setGmtStarted(resultSet.getTimestamp("gmt_started"));
                stateInstance.setGmtEnd(resultSet.getTimestamp("gmt_end"));
                stateInstance.setServiceName(resultSet.getString("service_name"));
                stateInstance.setServiceMethod(resultSet.getString("service_method"));
                stateInstance.setServiceType(resultSet.getString("service_type"));
                stateInstance.setForUpdate(resultSet.getBoolean("is_for_update"));
                stateInstance.setStateIdCompensatedFor(resultSet.getString("state_id_compensated_for"));
                stateInstance.setStateIdRetriedFor(resultSet.getString("state_id_retried_for"));
                stateInstance.setSerializedInputParams(resultSet.getString("input_params"));
                stateInstance.setSerializedOutputParams(resultSet.getString("output_params"));
                stateInstance.setSerializedException(resultSet.getBytes("excep"));
                return stateInstance;
            }
        }, new Date(timeoutMilliseconds));

    }

    public StateMachineInstance queryActiveActivity(String id) {

        return this.selectOne(ACTIVITY_SQL, new ResultSetToObject<StateMachineInstance>() {
            @Override
            public StateMachineInstanceImpl toObject(ResultSet resultSet) throws SQLException {
                StateMachineInstanceImpl stateMachineInstance = new StateMachineInstanceImpl();

                stateMachineInstance.setId(resultSet.getString("id"));
                stateMachineInstance.setMachineId(resultSet.getString("machine_id"));
                stateMachineInstance.setTenantId(resultSet.getString("tenant_id"));
                stateMachineInstance.setParentId(resultSet.getString("parent_id"));
                stateMachineInstance.setBusinessKey(resultSet.getString("business_key"));
                stateMachineInstance.setGmtStarted(resultSet.getTimestamp("gmt_started"));
                stateMachineInstance.setGmtEnd(resultSet.getTimestamp("gmt_end"));
                stateMachineInstance.setStatus(ExecutionStatus.valueOf(resultSet.getString("status")));

                String compensationStatusName = resultSet.getString("compensation_status");
                if (StringUtils.hasLength(compensationStatusName)) {
                    stateMachineInstance.setCompensationStatus(ExecutionStatus.valueOf(compensationStatusName));
                }
                stateMachineInstance.setRunning(resultSet.getBoolean("is_running"));
                stateMachineInstance.setGmtUpdated(resultSet.getTimestamp("gmt_updated"));

                if (resultSet.getMetaData().getColumnCount() > 11) {
                    stateMachineInstance.setSerializedStartParams(resultSet.getString("start_params"));
                    stateMachineInstance.setSerializedEndParams(resultSet.getString("end_params"));
                    stateMachineInstance.setSerializedException(resultSet.getBytes("excep"));
                }
                return stateMachineInstance;
            }
        }, id);
    }

    public List<StateInstance> queryStateInstanceByTxid(String txId) {

        return this.selectList(EXCP_SQL, new ResultSetToObject<StateInstance>() {
            @Override
            public StateInstance toObject(ResultSet resultSet) throws SQLException {
                StateInstanceImpl stateInstance = new StateInstanceImpl();

                stateInstance.setId(resultSet.getString("id"));
                stateInstance.setMachineInstanceId(resultSet.getString("machine_inst_id"));
                stateInstance.setName(resultSet.getString("name"));
                stateInstance.setType(resultSet.getString("type"));
                stateInstance.setBusinessKey(resultSet.getString("business_key"));
                stateInstance.setStatus(ExecutionStatus.valueOf(resultSet.getString("status")));
                stateInstance.setGmtStarted(resultSet.getTimestamp("gmt_started"));
                stateInstance.setGmtEnd(resultSet.getTimestamp("gmt_end"));
                stateInstance.setServiceName(resultSet.getString("service_name"));
                stateInstance.setServiceMethod(resultSet.getString("service_method"));
                stateInstance.setServiceType(resultSet.getString("service_type"));
                stateInstance.setForUpdate(resultSet.getBoolean("is_for_update"));
                stateInstance.setStateIdCompensatedFor(resultSet.getString("state_id_compensated_for"));
                stateInstance.setStateIdRetriedFor(resultSet.getString("state_id_retried_for"));
                stateInstance.setSerializedInputParams(resultSet.getString("input_params"));
                stateInstance.setSerializedOutputParams(resultSet.getString("output_params"));
                stateInstance.setSerializedException(resultSet.getBytes("excep"));
                return stateInstance;
            }
        }, txId);

    }

    public StateMachine queryStateMachineDef(String txId) {

        return this.selectOne(STATE_DEF_SQL, new ResultSetToObject<StateMachine>() {
            @Override
            public StateMachine toObject(ResultSet resultSet) throws SQLException {
                StateMachineImpl stateMachine = new StateMachineImpl();
                stateMachine.setId(resultSet.getString("id"));
                stateMachine.setName(resultSet.getString("name"));
                stateMachine.setComment(resultSet.getString("comment_"));
                stateMachine.setVersion(resultSet.getString("ver"));
                stateMachine.setAppName(resultSet.getString("app_name"));
                stateMachine.setContent(resultSet.getString("content"));
                stateMachine.setGmtCreate(resultSet.getTimestamp("gmt_create"));
                stateMachine.setType(resultSet.getString("type"));
                String recoverStrategy = resultSet.getString("recover_strategy");
                if (io.seata.common.util.StringUtils.isNotBlank(recoverStrategy)) {
                    stateMachine.setRecoverStrategy(RecoverStrategy.valueOf(recoverStrategy));
                }
                stateMachine.setTenantId(resultSet.getString("tenant_id"));
                stateMachine.setStatus(StateMachine.Status.valueOf(resultSet.getString("status")));
                return stateMachine;
            }
        }, txId);

    }

    public List<StateMachine> queryAllStateMachineDef() {

        return this.selectList(ALL_STATE_DEF_SQL, new ResultSetToObject<StateMachine>() {
            @Override
            public StateMachine toObject(ResultSet resultSet) throws SQLException {
                StateMachineImpl stateMachine = new StateMachineImpl();
                stateMachine.setId(resultSet.getString("id"));
                stateMachine.setName(resultSet.getString("name"));
                stateMachine.setComment(resultSet.getString("comment_"));
                stateMachine.setVersion(resultSet.getString("ver"));
                stateMachine.setAppName(resultSet.getString("app_name"));
                stateMachine.setContent(resultSet.getString("content"));
                stateMachine.setGmtCreate(resultSet.getTimestamp("gmt_create"));
                stateMachine.setType(resultSet.getString("type"));
                String recoverStrategy = resultSet.getString("recover_strategy");
                if (io.seata.common.util.StringUtils.isNotBlank(recoverStrategy)) {
                    stateMachine.setRecoverStrategy(RecoverStrategy.valueOf(recoverStrategy));
                }
                stateMachine.setTenantId(resultSet.getString("tenant_id"));
                stateMachine.setStatus(StateMachine.Status.valueOf(resultSet.getString("status")));
                return stateMachine;
            }
        });

    }

    public List<StateMachineInstance> queryExcepActivity(long timeoutMilliseconds) {

        return this.selectList(EXCEP_ACTIVITY_SQL, new ResultSetToObject<StateMachineInstance>() {
            @Override
            public StateMachineInstanceImpl toObject(ResultSet resultSet) throws SQLException {
                StateMachineInstanceImpl stateMachineInstance = new StateMachineInstanceImpl();

                stateMachineInstance.setId(resultSet.getString("id"));
                stateMachineInstance.setMachineId(resultSet.getString("machine_id"));
                stateMachineInstance.setTenantId(resultSet.getString("tenant_id"));
                stateMachineInstance.setParentId(resultSet.getString("parent_id"));
                stateMachineInstance.setBusinessKey(resultSet.getString("business_key"));
                stateMachineInstance.setGmtStarted(resultSet.getTimestamp("gmt_started"));
                stateMachineInstance.setGmtEnd(resultSet.getTimestamp("gmt_end"));
                stateMachineInstance.setStatus(ExecutionStatus.valueOf(resultSet.getString("status")));

                String compensationStatusName = resultSet.getString("compensation_status");
                if (StringUtils.hasLength(compensationStatusName)) {
                    stateMachineInstance.setCompensationStatus(ExecutionStatus.valueOf(compensationStatusName));
                }
                stateMachineInstance.setRunning(resultSet.getBoolean("is_running"));
                stateMachineInstance.setGmtUpdated(resultSet.getTimestamp("gmt_updated"));

                if (resultSet.getMetaData().getColumnCount() > 11) {
                    stateMachineInstance.setSerializedStartParams(resultSet.getString("start_params"));
                    stateMachineInstance.setSerializedEndParams(resultSet.getString("end_params"));
                    stateMachineInstance.setSerializedException(resultSet.getBytes("excep"));
                }
                return stateMachineInstance;
            }
        }, new Date(timeoutMilliseconds));
    }
}
