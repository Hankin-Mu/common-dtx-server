package com.server.example.starter.service;

import com.alipay.sofa.rpc.api.GenericService;
import com.alipay.sofa.rpc.bootstrap.ConsumerBootstrap;
import com.alipay.sofa.rpc.bootstrap.ProviderBootstrap;
import com.alipay.sofa.rpc.config.ConsumerConfig;
import com.alipay.sofa.rpc.config.ProviderConfig;
import com.alipay.sofa.rpc.config.RegistryConfig;
import com.alipay.sofa.rpc.context.RpcRuntimeContext;
import com.server.example.starter.sys.ServiceNameManager;
import com.server.example.starter.util.SagaContextHolder;
import io.seata.saga.engine.exception.EngineExecutionException;
import io.seata.saga.engine.invoker.impl.SpringBeanServiceInvoker;
import io.seata.saga.statelang.domain.impl.ServiceTaskStateImpl;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.NoSuchBeanDefinitionException;
import org.springframework.context.ApplicationContext;

import java.math.BigDecimal;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/**
 * @author muhai
 * @version 1.0
 * @Class: SagaAwareServiceInvoker
 * @description: TODO
 * @date 2025/10/7 23:53
 */
public class SagaAwareServiceInvoker extends SpringBeanServiceInvoker {
    private final static Logger logger = LoggerFactory.getLogger(SagaAwareServiceInvoker.class);

    private static final ConcurrentMap<String, GenericService> CACHE = new ConcurrentHashMap<>();

    private final ApplicationContext applicationContext;

    // 缓存 GenericService 客户端实例
    private final Map<String, GenericService> genericServiceCache = new ConcurrentHashMap<>();

    public SagaAwareServiceInvoker(ApplicationContext applicationContext){
        this.applicationContext = applicationContext;
    }

    @Override
    protected Object doInvoke(ServiceTaskStateImpl state, Object[] input) throws Throwable {
        try {
            // 尝试本地 Bean 调用
            return super.doInvoke(state, input);
        } catch (NoSuchBeanDefinitionException ex) {
            try {
                logger.warn("Saga local bean '{}' not found, fallback to SOFA RPC generic invoke.", state.getServiceName());
                return invokeRemoteGeneric(state, input);
            } catch (Throwable e) {
                logger.error("Saga remote generic invoke failed for service: {}.{}()", state.getServiceName(), state.getServiceMethod(), e);
                throw new RuntimeException(e);
            }
        }
    }

    /**
     * 使用 SOFA RPC 泛化调用远程服务
     */
    protected Object invokeRemoteGeneric(ServiceTaskStateImpl state, Object[] input) throws Throwable {
        try {
            Class serviceClass = ServiceNameManager.getServiceClass(state.getServiceName());

            if(serviceClass == null){
                throw new EngineExecutionException("Service not registered: " + state.getServiceName());
            }

            //需要限定  rpc服务提供者暴露的uniqueId 与 state.getServiceName() 一致
            String key = serviceClass.getName() + ":" + state.getServiceName();
            GenericService invokeService = CACHE.computeIfAbsent(key, k -> {
                ConsumerConfig<GenericService> cfg = new ConsumerConfig<GenericService>()
                        .setInterfaceId(serviceClass.getName())
                        .setUniqueId(state.getServiceName())
                        .setProtocol("bolt")
                        .setTimeout(30000)
                        .setGeneric(true)
                        .setDirectUrl("127.0.0.1:12201")   //test
//                        .setRegistry(new RegistryConfig()
//                            .setAddress("192.168.222.135:2181")
//                            .setProtocol("zookeeper"))
                        ;
                return cfg.refer();
            });

            // 参数类型全限定名数组
            String[] paramTypes = new String[state.getParameterTypes().size()];
            for (int i = 0; i < paramTypes.length; i++) {
                paramTypes[i] = state.getParameterTypes().get(i);
                SagaContextHolder.put(serviceClass.getName(), Map.of(
                        paramTypes[i], input[i]
                ));
            }

            Object result = invokeService.$genericInvoke(state.getServiceMethod(), paramTypes, input);
            logger.info("Saga generic RPC invoke success: {}.{}(); result={}", state.getServiceName(), state.getServiceMethod(),result.toString());

            SagaContextHolder.put(serviceClass.getName(), Map.of(serviceClass.getName(), Map.of(
                    "result", result
            )));

            return result;
        } catch (Throwable t) {
            logger.error("Saga generic RPC invoke failed: {}.{}()",  state.getServiceName(), state.getServiceMethod(), t);
            throw new EngineExecutionException("Saga remote generic invocation failed for interface: " +  state.getServiceName());
        }
    }
}
