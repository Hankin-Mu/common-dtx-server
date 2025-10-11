package com.server.example.starter.listener;

import com.alipay.sofa.common.utils.StringUtil;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.server.example.starter.sys.ServiceNameManager;
import com.server.example.starter.temp.SagaStoreDaoImpl;
import io.seata.saga.statelang.domain.StateMachine;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.ApplicationListener;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * @author muhai
 * @version 1.0
 * @Class: ServiceNameLoadListener
 * @description: TODO
 * @date 2025/10/8 19:42
 */
@Component
public class ServiceNameLoadListener implements ApplicationListener<ApplicationReadyEvent> {
    private static final Logger logger = LoggerFactory.getLogger(ServiceNameLoadListener.class);

    private final ObjectMapper objectMapper = new ObjectMapper();

    private final SagaStoreDaoImpl sagaStoreDao;

    public ServiceNameLoadListener(SagaStoreDaoImpl sagaStoreDao) {
        this.sagaStoreDao = sagaStoreDao;
    }

    @Override
    public void onApplicationEvent(ApplicationReadyEvent event) {
        try {
            // 1. 查询所有状态机定义
            List<StateMachine> stateMachines = sagaStoreDao.queryAllStateMachineDef();

            // 2. 解析并注册服务名称
            stateMachines.stream().forEach(sm -> {
                if(StringUtil.isEmpty(sm.getContent())){
                    logger.error("StateMachine content is empty for id: " + sm.getName());
                    return;
                }
                parseAndRegister(sm.getContent());
            });
            logger.info("Service names loaded and registered successfully.");
            logger.info("ServiceNameManager contents: " + ServiceNameManager.getAll().toString());
        } catch (Exception e) {
            logger.error("Error loading and registering service names", e);
        }
    }

    private void parseAndRegister(String content) {
        try {
            JsonNode rootNode = objectMapper.readTree(content);

            JsonNode states = rootNode.get("States");
            if (states != null) {
                Map<String, Class> map = new HashMap<>();
                for (JsonNode stateNode : states) {
                    if(stateNode.get("Type") == null || !stateNode.get("Type").asText().equals("ServiceTask")){
                        continue;
                    }

                    String serviceName = stateNode.path("ServiceName").asText(null);
                    String serviceClassName = stateNode.path("ActionClass").asText(null);
                    if (serviceName != null && serviceClassName != null) {
                        try {
                            Class<?> clazz = Class.forName(serviceClassName);
                            map.put(serviceName, clazz);
                        } catch (ClassNotFoundException e) {
                           logger.error("Class not found: " + serviceClassName, e);
                        }
                    }
                }
                // 批量注册
                ServiceNameManager.registerService(map);
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
    }
}
