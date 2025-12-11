package com.server.example.starter.service.impl;


import com.alipay.dtx.client.saga.config.DtxSagaStateMachineConfig;
import com.alipay.sofa.dtx.client.aop.ComponentScanner;
import com.server.example.starter.domain.Result;
import com.server.example.starter.service.SagaInvokeService;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.seata.saga.engine.StateMachineEngine;
import io.seata.saga.engine.impl.ProcessCtrlStateMachineEngine;
import io.seata.saga.rm.StateMachineEngineHolder;
import io.seata.saga.statelang.domain.DomainConstants;
import io.seata.saga.statelang.domain.ExecutionStatus;
import io.seata.saga.statelang.domain.StateMachineInstance;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.core.io.support.ResourcePatternResolver;

import javax.sql.DataSource;
import java.io.IOException;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.RejectedExecutionHandler;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;

/**
 * @author muhai
 * @version 1.0
 * @Class: SagaInvokeServiceImpl
 * @description: TODO
 * @date 2025/8/12 19:45
 */
public class SagaInvokeServiceImpl implements SagaInvokeService {
    protected final static Logger logger = LoggerFactory.getLogger(SagaInvokeServiceImpl.class);

    private StateMachineEngine stateMachineEngine;

    @Override
    public Result executeSaga(Map<String, Object> request, String clazz) {
        Result result = new Result();
        result.setSuccess(false);
        try {
            logger.info("server端开始saga调用，入参【{}】,【{}】", request, clazz);

            String businessKey = (String) request.get("businessKey");

            String stateMachineName = request.get("stateMachine") != null ? (String) request.get("stateMachine") : clazz+"_saga_statelang.json";
            ObjectMapper mapper = new ObjectMapper();
            Map<String, Object> params = mapper.convertValue(request, Map.class);

            logger.info("开始SAGA状态机流程：【{}】",stateMachineName);
            StateMachineInstance inst = stateMachineEngine.startWithBusinessKey(stateMachineName, null, businessKey, params);

            if (ExecutionStatus.SU.equals(inst.getStatus())
                    && inst.getCompensationStatus() == null) {
                //正向状态为成功, 补偿状态为空（没为触发回滚），则交易成功
                result.setSuccess(true);
                result.setRt(inst.getContext());
                result.setMsg("已成功执行过");
            } else if(ExecutionStatus.SU.equals(inst.getCompensationStatus())){
                result.setSuccess(true);
                result.setRt(inst.getContext());
                result.setMsg("回滚已成功执行过");
            }else {
                //如果执行到了Fail节点会有errorCode和errorMessage
                String errorCode = (String) inst.getContext().get(DomainConstants.VAR_NAME_STATEMACHINE_ERROR_CODE);
                String errorMessage = (String) inst.getContext().get(DomainConstants.VAR_NAME_STATEMACHINE_ERROR_MSG);
                logger.info("ErrorCode:" + errorCode + ", ErrorMsg:" + errorMessage + ", exception: " + inst.getException());
                result.setSuccess(false);
                result.setRt(inst.getContext());
                result.setMsg("ErrorCode:" + errorCode + ", ErrorMsg:" + errorMessage + ", exception: " + inst.getException());
            }

        } catch (Throwable t) {
            logger.error("SAGA交易执行失败", t);
            throw new RuntimeException(t);
        }
        return result;
    }

    @Bean
    public ComponentScanner componentScanner() {
        ComponentScanner componentScanner = new ComponentScanner();
        return componentScanner;
    }


    @Bean
    public ThreadPoolExecutor.CallerRunsPolicy callerRunsPolicy() {
        // 返回一个CallerRunsPolicy实例
        return new ThreadPoolExecutor.CallerRunsPolicy();
    }

    @Bean
    public ThreadPoolExecutor threadPoolExecutorFactoryBean(RejectedExecutionHandler callerRunsPolicy) {
        ThreadPoolExecutor threadPoolExecutor = new ThreadPoolExecutor(
                10, // core pool size
                20, // maximum pool size
                60L, // keep-alive time for idle threads
                java.util.concurrent.TimeUnit.SECONDS, // time unit for keep-alive time
                new LinkedBlockingQueue<>(100), // work queue,
                new ThreadFactory() {
                    @Override
                    public Thread newThread(Runnable r) {
                        return new Thread("dtx-saga-thread-" + r.hashCode());
                    }
                },
                callerRunsPolicy // rejection policy
        );

        return threadPoolExecutor;
    }

    @Bean
    public DtxSagaStateMachineConfig dtxSagaStateMachineConfig(DataSource dataSource, ThreadPoolExecutor threadPoolExecutor) throws IOException {
        ResourcePatternResolver resolver = new PathMatchingResourcePatternResolver();
        Resource[] resources = resolver.getResources("classpath:statelang/*.json");

        DtxSagaStateMachineConfig config = new DtxSagaStateMachineConfig();
        config.setDataSource(dataSource);
        config.setResources(resources);
        config.setEnableAsync(true);
        config.setThreadPoolExecutor(threadPoolExecutor);
        config.setSagaBranchRegisterEnable(true);

        return config;
    }

    @Bean("stateMachineEngine")
    public ProcessCtrlStateMachineEngine processCtrlStateMachineEngine(DtxSagaStateMachineConfig dtxSagaStateMachineConfig) throws IOException {
        ProcessCtrlStateMachineEngine processCtrlStateMachineEngine = new ProcessCtrlStateMachineEngine();
        processCtrlStateMachineEngine.setStateMachineConfig(dtxSagaStateMachineConfig);

        return processCtrlStateMachineEngine;
    }

    @Bean
    public StateMachineEngineHolder stateMachineEngineHolder(StateMachineEngine stateMachineEngine){
        StateMachineEngineHolder stateMachineEngineHolder = new StateMachineEngineHolder();
        // 这里可以设置默认的状态机引擎，如果需要的话
        stateMachineEngineHolder.setStateMachineEngine(stateMachineEngine);
        return stateMachineEngineHolder;
    }

    public SagaInvokeServiceImpl(StateMachineEngine stateMachineEngine) {
        this.stateMachineEngine = stateMachineEngine;
    }
}
