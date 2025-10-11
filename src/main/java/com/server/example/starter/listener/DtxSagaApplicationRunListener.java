package com.server.example.starter.listener;

import com.alipay.dtx.rpc.server.impl.RpcServer;
import com.server.example.starter.mockserver.MockServerMessageHandler;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ConfigurableBootstrapContext;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.SpringApplicationRunListener;
import org.springframework.core.env.ConfigurableEnvironment;

/**
 * @author muhai
 * @version 1.0
 * @Class: DtxSagaApplicaitonListener
 * @description: TODO
 * @date 2025/8/28 17:59
 */

public class DtxSagaApplicationRunListener implements SpringApplicationRunListener {
    private static final Logger logger = LoggerFactory.getLogger(DtxSagaApplicationRunListener.class);
    private  SpringApplication application;
    private  String[] args;


    public DtxSagaApplicationRunListener(SpringApplication application, String[] args) {
        this.application = application;
        this.args = args;
        logger.info("DtxSagaApplicationRunListener constructor called!");
    }

    @Override
    public void  environmentPrepared(ConfigurableBootstrapContext bootstrapContext,
                                     ConfigurableEnvironment environment) {
        logger.info("DtxSagaApplicationRunListener environmentPrepared - 在环境变量准备之后执行");
        logger.info("2. DtxSagaApplicationRunListener environmentPrepared - Environment 已准备好");

        try {
            boolean enabled = environment.getProperty("s3c.dtx.saga.server.enabled", Boolean.class, false);
            String serverHost = environment.getProperty("com.alipay.dtx.server.hosts","127.0.0.1");

            logger.info("Saga server 配置: enabled={}, host={}", enabled, serverHost);

            if (!enabled) {
                logger.warn("Saga server 未启用，请检查配置项: s3c.dtx.saga.server.enabled=true");
                return;
            }

            if (!"127.0.0.1".equals(serverHost)) {
                logger.error("dtx server 当前只支持本地 127.0.0.1，不支持远端: {}", serverHost);
                return;
            }

            // 初始化 dtx server
            logger.info("dtx server starting....");
            RpcServer rpcServer = new RpcServer();
            MockServerMessageHandler mockServerMessageHandler = new MockServerMessageHandler();
            mockServerMessageHandler.setRpcServer(rpcServer);
            rpcServer.setServerMessageHandler(mockServerMessageHandler);

//            SagaServerMessageHandler serverMessageHandler = new SagaServerMessageHandler();
//            SagaTransactionExecutor executor = new SagaTransactionExecutor();
//            executor.setRpcServer(rpcServer);
//            serverMessageHandler.setTransactionExecutor(executor);
//            rpcServer.setServerMessageHandler(serverMessageHandler);

            rpcServer.init();

            logger.info("dtx server init finish....");

        } catch (Exception e) {
            logger.error("dtx server init 出错！", e);
            throw new RuntimeException(e);
        }
    }
}