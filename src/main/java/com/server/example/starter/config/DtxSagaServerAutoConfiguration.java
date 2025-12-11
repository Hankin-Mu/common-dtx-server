package com.server.example.starter.config;

import com.alipay.dtx.client.saga.config.DtxSagaStateMachineConfig;
import com.alipay.sofa.common.utils.StringUtil;
import com.alipay.sofa.dtx.client.aop.ComponentScanner;
import com.server.example.starter.properties.DtxSagaServerProperties;
import com.server.example.starter.service.SagaAwareServiceInvoker;
import com.server.example.starter.service.SagaInvokeService;
import com.server.example.starter.service.SagaTableInitializerService;
import com.server.example.starter.service.impl.SagaInvokeServiceImpl;
import com.server.example.starter.temp.SagaRecoveryManagerService;
import com.server.example.starter.temp.SagaStoreDaoImpl;
import com.server.example.starter.util.RedisDistributedLock;
import io.seata.saga.engine.StateMachineEngine;
import io.seata.saga.engine.impl.ProcessCtrlStateMachineEngine;
import io.seata.saga.engine.invoker.ServiceInvokerManager;
import io.seata.saga.rm.StateMachineEngineHolder;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.DependsOn;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.core.io.support.ResourcePatternResolver;
import redis.clients.jedis.Jedis;
import redis.clients.jedis.JedisPool;

import javax.sql.DataSource;
import java.io.IOException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.RejectedExecutionHandler;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;

@Configuration
@ConditionalOnClass({DataSource.class})
@ConditionalOnBean({DataSource.class})
@ComponentScan("com.server.example.starter")
@EnableConfigurationProperties(DtxSagaServerProperties.class)
@ConditionalOnProperty(prefix = "s3c.dtx.saga.server", name = "enabled", havingValue = "true", matchIfMissing = true)
public class DtxSagaServerAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public ComponentScanner componentScanner() {
        ComponentScanner componentScanner = new ComponentScanner();
        return componentScanner;
    }


    @Bean
    @ConditionalOnMissingBean
    public ThreadPoolExecutor.CallerRunsPolicy callerRunsPolicy() {
        // 返回一个CallerRunsPolicy实例
        return new ThreadPoolExecutor.CallerRunsPolicy();
    }

    @Bean
    @ConditionalOnMissingBean
    public ThreadPoolExecutor threadPoolExecutor(RejectedExecutionHandler callerRunsPolicy) {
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
    @DependsOn("dtxDataSource")  // 指定依赖 DataSource
    @ConditionalOnMissingBean
    public DtxSagaStateMachineConfig dtxSagaStateMachineConfig(@Qualifier("dtxDataSource") DataSource dataSource, ThreadPoolExecutor threadPoolExecutor) throws IOException {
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
    @ConditionalOnMissingBean
    public ProcessCtrlStateMachineEngine processCtrlStateMachineEngine(DtxSagaStateMachineConfig dtxSagaStateMachineConfig, ThreadPoolExecutor threadPoolExecutor) throws IOException {
        ProcessCtrlStateMachineEngine processCtrlStateMachineEngine = new ProcessCtrlStateMachineEngine();
        processCtrlStateMachineEngine.setStateMachineConfig(dtxSagaStateMachineConfig);

        //用于实现SAGA对于参与者服务的本地调用和远程范化调用
        // TODO: 2025/10/8 范化调用，待实现
        ServiceInvokerManager invokerManager = dtxSagaStateMachineConfig.getServiceInvokerManager();
        if (invokerManager == null) {
            invokerManager = new ServiceInvokerManager();
        }

        SagaAwareServiceInvoker awareServiceInvoker = new SagaAwareServiceInvoker((dtxSagaStateMachineConfig.getApplicationContext()));
        awareServiceInvoker.setThreadPoolExecutor(threadPoolExecutor);
        invokerManager.putServiceInvoker("genericInvoke", awareServiceInvoker);
        dtxSagaStateMachineConfig.setServiceInvokerManager(invokerManager);

        return processCtrlStateMachineEngine;
    }

    @Bean
    @ConditionalOnMissingBean
    public StateMachineEngineHolder stateMachineEngineHolder(@Qualifier("stateMachineEngine") StateMachineEngine stateMachineEngine){
        StateMachineEngineHolder stateMachineEngineHolder = new StateMachineEngineHolder();
        // 这里可以设置默认的状态机引擎，如果需要的话
        stateMachineEngineHolder.setStateMachineEngine(stateMachineEngine);
        return stateMachineEngineHolder;
    }

    @Bean
    @ConditionalOnMissingBean
    public SagaInvokeService sagaInvokeService(@Qualifier("stateMachineEngine")StateMachineEngine stateMachineEngine) {
        return new SagaInvokeServiceImpl(stateMachineEngine);
    }

    @Bean
    @ConditionalOnMissingBean
    public SagaTableInitializerService sagaTableInitializerService(@Qualifier("dtxDataSource") DataSource dataSource, DtxSagaServerProperties dtxSagaServerProperties) {
        return new SagaTableInitializerService(dataSource,dtxSagaServerProperties);
    }

    @Bean
    @ConditionalOnMissingBean
    public SagaStoreDaoImpl sagaStoreDaoImpl(@Qualifier("dtxDataSource") DataSource dataSource) {
        return new SagaStoreDaoImpl(dataSource);
    }

    @Bean
    @ConditionalOnMissingBean
    public SagaRecoveryManagerService sagaRecoveryManagerService(DtxSagaServerProperties dtxSagaServerProperties,
                                                                 StateMachineEngine stateMachineEngine,
                                                                 SagaStoreDaoImpl sagaStoreDaoImpl,
                                                                 RedisDistributedLock redisDistributedLock) {
        return new SagaRecoveryManagerService(dtxSagaServerProperties, stateMachineEngine, sagaStoreDaoImpl, redisDistributedLock);
    }

    @Bean
    public JedisPool jedisPool(DtxSagaServerProperties dtxSagaServerProperties){
        if(!StringUtil.isEmpty(dtxSagaServerProperties.getRedisHost())){
            String[] hostPort = dtxSagaServerProperties.getRedisHost().split(":");
            String host = hostPort[0];
            int port = 6379; // 默认端口
            if(hostPort.length > 1){
                port = Integer.parseInt(hostPort[1]);
            }
            return new JedisPool(host, port);
        } else{
            throw new IllegalArgumentException("Redis host is not configured properly in DtxSagaServerProperties.");
        }
    }

    @Bean
    @DependsOn("jedisPool")
    @ConditionalOnMissingBean
    public RedisDistributedLock redisDistributedLock(JedisPool jedisPool,DtxSagaServerProperties dtxSagaServerProperties){
        return new RedisDistributedLock(jedisPool,dtxSagaServerProperties);
    }
}