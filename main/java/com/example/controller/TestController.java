package com.example.controller;

import com.alipay.sofa.rpc.api.GenericService;
import com.alipay.sofa.rpc.config.ConsumerConfig;
import com.alipay.sofa.rpc.config.RegistryConfig;
import com.alipay.sofa.runtime.api.annotation.SofaReference;
import com.alipay.sofa.runtime.api.annotation.SofaReferenceBinding;
import com.example.domain.DtxStateMachineDefBo;
import com.example.service.SagaStateLangMachineStoreService;
import io.seata.saga.statelang.domain.impl.StateMachineImpl;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Map;

/**
 * @author muhai
 * @version 1.0
 * @Class: TestController
 * @description: TODO
 * @date 2025/8/5 20:13
 */
@RestController
@RequestMapping("/test")
public class TestController {

    @RequestMapping("/hello")
    public String test(){
        return "this is a test message!";
    }

    @SofaReference(uniqueId = "sagaStateLangMachineStoreService",
        interfaceType = com.example.service.SagaStateLangMachineStoreService.class, jvmFirst = false,
        binding = @SofaReferenceBinding(bindingType = "bolt", timeout = 3000))
    private SagaStateLangMachineStoreService service;

    @RequestMapping("/sofaRpcGenericInvoke")
    public String test2(){

        ConsumerConfig<GenericService> consumerConfig = new ConsumerConfig<GenericService>()
                .setInterfaceId("com.service.saga.service.FirstSagaAction")
                .setGeneric(true)
                .setUniqueId("firstSagaAction")
                .setProtocol("bolt")
                .setRegistry(new RegistryConfig()
                        .setAddress("192.168.222.135:2181")
                        .setProtocol("zookeeper"));
        GenericService testService = consumerConfig.refer();


        String[] parameterTypes = new String[] {
                "java.lang.String",             // businessKey
                "java.lang.String",             // accountNo
                "java.math.BigDecimal",         // amount
                "java.util.Map"                 // extParams
        };

        Object[] args = new Object[] {
                "order123",                     // businessKey
                "acct001",                      // accountNo
                new BigDecimal("100.00"),      // amount
                Map.of("reason", "refund")     // extParams
        };

        boolean result = (boolean) testService.$genericInvoke("amountMinus",
                parameterTypes, args);


        return "sofa rpc generic invoke, successful! Result: " + result + "";
    }

    @RequestMapping("/storeMachineLang")
    public String testStoreMachineLang(){
        List<DtxStateMachineDefBo> list = new ArrayList<>();
        DtxStateMachineDefBo stateMachine = new DtxStateMachineDefBo();
        stateMachine.setId("1111");
        stateMachine.setAppName("storetest");
        stateMachine.setContent("test-test");
        stateMachine.setType("STATE_LANG");
        stateMachine.setName("test");
        stateMachine.setComment("test");
        stateMachine.setVer("test");
        stateMachine.setGmtCreate(new Date());
        stateMachine.setRecoverStrategy("null");
        stateMachine.setTenantId("server-service");
        stateMachine.setStatus("1");

        list.add(stateMachine);

        boolean isSuccess = service.store(list);

        System.out.println("调用结果：" + isSuccess);

        return "调用完成！！！！！";
    }
}