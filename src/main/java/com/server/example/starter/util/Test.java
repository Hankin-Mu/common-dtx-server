package com.server.example.starter.util;

import java.io.File;
import java.math.BigDecimal;
import java.util.*;

/**
 * @author muhai
 * @version 1.0
 * @Class: Test
 * @description: TODO
 * @date 2025/10/19 21:59
 */
public class Test {
    // ===== 示例 DTO =====
    public static class FooInputDTO {
        public String fooInput;
        public String throwException;
        public String sleepTime;
        public boolean isOk;
    }

    public static class BarInputDTO {
        public String barInput;
        public String throwException;
        public String sleepTime;
        public boolean success;
    }

    public static class FooOutputDTO {
        public boolean success;
        public String code;
        public String message;
    }

    public static class ServiceA {
        public FooOutputDTO doA(FooInputDTO input) {
            return null;
        }
    }

    public static class ServiceB {
        public boolean doB(String param1, String param2, Map<String, String> param3) {
            return false;
        }
    }

    public static class BaseRequest{
        private Date txnDate;
        private String orgNum;
    }

    public static class CoplRequest extends BaseRequest{
        public boolean success;
        public String code;
        public BigDecimal amount;

        private BarInputDTO barInputDTO;
    }

    public static class Response{
        private boolean success;
    }

    static interface A{
        String test(String name);
        String testCompensate(String name);
    }

    static interface B{
        Response insert(CoplRequest coplRequest);
        Response insertCompensate(CoplRequest coplRequest);
    }

    // ===== main 测试 =====
    public static void main(String[] args) throws Exception {
        // ==== 示例1：顺序节点 A->B->C->D->E，E 为尾节点 ====
//        List<Participant> seqParticipants = Arrays.asList(
//                Participant.builder("A", "doA", FooInputDTO.class).build(),
//                Participant.builder("B", "doB", FooInputDTO.class).build(),
//                Participant.builder("C", "doC", FooInputDTO.class).build(),
//                Participant.builder("D", "doD", FooInputDTO.class).build(),
//                Participant.builder("E", "doE", FooInputDTO.class).isLastNode(true).build()
//        );
//        Map<String, Object> sm1 = generateStateMachine(seqParticipants, "SeqStateMachine");
//        File f1 = writeStateMachineToFile(sm1, "seq_state_machine");
//        System.out.println("顺序状态机生成: " + f1.getAbsolutePath());
//
//        String fooJson = "{ \"fooInput\":\"$.[a]\", \"throwException\":null, \"sleepTime\":null }";
//        String barJson = "{ \"barInput\":\"$.[fooResult]\", \"throwException\":null, \"sleepTime\":null }";
//
//
//        // ==== 示例1：顺序节点 A->B->C->D->E，E 为尾节点 ====  方式2
//        List<Participant> seqParticipants_2 = Arrays.asList(
//                Participant.builder(ServiceA.class, "doA", CoplRequest.class).build(),
//                Participant.builder(ServiceB.class, "doB", FooInputDTO.class).build(),
//                Participant.builder(FooInputDTO.class, "doC", FooInputDTO.class).build(),
//                Participant.builder(FooInputDTO.class, "doD", FooInputDTO.class).build(),
//                Participant.builder(FooInputDTO.class, "doE", FooInputDTO.class).isLastNode(true).build()
//        );
//        Map<String, Object> sm1_2 = generateStateMachine(seqParticipants_2, "SeqStateMachine_2");
//        File f1_2 = writeStateMachineToFile(sm1_2, "seq_state_machine_2");
//        System.out.println("顺序状态机生成: " + f1_2.getAbsolutePath());
//
//        String fooJson_2 = "{ \"fooInput\":\"$.[a]\", \"throwException\":null, \"sleepTime\":null }";
//        String barJson_2 = "{ \"barInput\":\"$.[fooResult]\", \"throwException\":null, \"sleepTime\":null }";


        // ==== 示例1：顺序节点 A->B->C->D->E，E 为尾节点 ====  方式3
        List<SagaStateMachineGeneratorService.Participant> seqParticipants_3 = Arrays.asList(
                SagaStateMachineGeneratorService.Participant.builder(A.class, "test", String.class).build(),
                SagaStateMachineGeneratorService.Participant.builder(B.class, "insert", CoplRequest.class).build()
        );
        Map<String, Object> sm1_3 = SagaStateMachineGeneratorService.generateStateMachine(seqParticipants_3, "SeqStateMachine_3");
        File f1_3 = SagaStateMachineGeneratorService.writeStateMachineToFile(sm1_3, "seq_state_machine_3");
        System.out.println("顺序状态机生成: " + f1_3.getAbsolutePath());

        String fooJson_3 = "{ \"fooInput\":\"$.[a]\", \"throwException\":null, \"sleepTime\":null }";
        String barJson_3 = "{ \"barInput\":\"$.[fooResult]\", \"throwException\":null, \"sleepTime\":null }";



        // ==== 示例2：Choice 分支 ====
        //                        |--- B  -- B2  -- B3 -|
        //      A  --  choice   --                      |----END
        //                        |--- C  -- C2  -- C3 -|
//        List<Participant> participants2 = Arrays.asList(
//                Participant.builder("A", "doA", FooInputDTO.class)
//                        .compensateMethod("compensateA")
//                        .inputJson(fooJson)
//                        .choices(Arrays.asList(
//                                new ChoiceNode("code", "1", "B", "fooResult"),
//                                new ChoiceNode("code", "2", "C", "fooResult")
//                        ))
//                        .defaultNext("Fail")
//                        .build(),
//                Participant.builder("B", "doB", BarInputDTO.class)
//                        .compensateMethod("compensateB")
//                        .inputJson(barJson)
//                        .build(),
//                Participant.builder("B2", "doB2", BarInputDTO.class)
//                        .inputJson(barJson)
//                        .build(),
//                Participant.builder("B3", "doB3", BarInputDTO.class)
//                        .inputJson(barJson)
//                        .isLastNode(true)
//                        .build(),
//                Participant.builder("C", "doC", FooInputDTO.class).inputJson(fooJson).build(),
//                Participant.builder("C2", "doC2", FooInputDTO.class).inputJson(fooJson).build(),
//                Participant.builder("C3", "doC3", FooInputDTO.class)
//                        .inputJson(fooJson)
//                        .isLastNode(true)
//                        .build()
//        );
//
//        Map<String, Object> stateMachine2 = generateStateMachine(participants2, "ChoiceStateMachine");
//        File generatedFile2 = writeStateMachineToFile(stateMachine2, "saga_choice_machine");
//        System.out.println("Saga状态机JSON已生成: " + generatedFile2.getAbsolutePath());
//
//        // ==== 示例3：两步转账，布尔判断 ====
//        List<Participant> participants3 = Arrays.asList(
//                Participant.builder("firstSagaAction", "amountMinus", FooInputDTO.class)
//                        //.serviceType(com.rpc.example.service.saga.service.FirstSagaAction.class)
//                        .compensateMethod("compensateMinus")
//                        .inputJson(fooJson)
//                        .choices(Arrays.asList(
//                                new ChoiceNode("true", "secondSagaAction", "amountMinusResult"),
//                                new ChoiceNode("false", "CompensationTrigger", "amountMinusResult")
//                        ))
//                        .defaultNext("Fail")
//                        .build(),
//                Participant.builder("secondSagaAction", "amountAdd", BarInputDTO.class)
//                        //.serviceType(com.web.example.service.saga.SecondSagaAction.class)2`2
//                        .compensateMethod("compensateAdd")
//                        .inputJson(barJson)
//                        .choices(Arrays.asList(
//                                new ChoiceNode("true", "Succeed", "amountAddResult"),
//                                new ChoiceNode("false", "CompensationTrigger", "amountAddResult")
//                        ))
//                        .defaultNext("Fail")
//                        .build()
//        );
//
//        Map<String, Object> stateMachine3 = generateStateMachine(participants3, "TransferStateMachine");
//        File generatedFile3 = writeStateMachineToFile(stateMachine3, "transfer_generate_machine");
//        System.out.println("Saga状态机JSON已生成: " + generatedFile3.getAbsolutePath());
//
//        // ==== 示例4：I&O 测试 ====
//        List<Participant> participants4 = Arrays.asList(
//                Participant.builder("A", "doA", FooInputDTO.class).inputJson(fooJson).build(),
//                Participant.builder("B", "doB", BarInputDTO.class).inputJson(barJson).build()
//        );
//        Map<String, Object> sm4 = generateStateMachine(participants4, "I&OTestStateMachine");
//        File f4 = writeStateMachineToFile(sm4, "test_i&o_machine");
//        System.out.println("状态机JSON生成: " + f4.getAbsolutePath());
//
//        // ==== 示例5：顺序节点 serviceA -> serviceB，每个节点都带 Retry ====
//        List<Participant> retryParticipants = Arrays.asList(
//                Participant.builder("serviceA", "doServiceA", FooInputDTO.class)
//                        .retryNode(new RetryNode(2, 3, 2.0)) // serviceA 重试策略：每 2 秒重试，最多 3 次，退避倍数 2.0
//                        .build(),
//
//                Participant.builder("serviceB", "doServiceB", BarInputDTO.class)
//                        .retryNode(new RetryNode(1, 5, 1.5)) // serviceB 重试策略：每 1 秒重试，最多 5 次，退避倍数 1.5
//                        .isLastNode(true) // 尾节点
//                        .build()
//        );
//
//        Map<String, Object> retryStateMachine = generateStateMachine(retryParticipants, "RetrySequenceStateMachine");
//        File retryFile = writeStateMachineToFile(retryStateMachine, "retry_sequence_machine");
//        System.out.println("示例5 顺序节点 + 各自 Retry 状态机JSON已生成: " + retryFile.getAbsolutePath());


        // ==== 示例2：顺序节点 A -> B -> C -> D，D 为尾节点,其中B为非标准SAGA节点  验证节点间参数映射 ====  方式3
        //map<targetNode,map<targetField,sourceField>>
        //map<B,map<request.custNo,A.request.custNo>
        //map<B,map<reqeust.custNo,A.resultDto.custNo>
        //targNode格式为：     SimpleService  则为simpleService
        //targetField格式为：  ComplexParamRequest.custNo
        //sourceField格式为：  ParamPassService.ComplexParamRequest.custNo

//        List<SagaStateMachineGeneratorService.Participant> seqParticipants_7 = Arrays.asList(
//                SagaStateMachineGeneratorService.Participant.builder(SimpleService.class, "test", String.class).build(),
//                SagaStateMachineGeneratorService.Participant.builder(NonSagaService.class, "query", String.class).build(),
//                SagaStateMachineGeneratorService.Participant.builder(ComplexParamService.class, "insert", ComplexParamRequest.class).build(),
//                SagaStateMachineGeneratorService.Participant.builder(ParamPassService.class, "insert", ParamPassRequest.class).build()
//        );
//        Map<String, Object> sm1_7 = generateStateMachine(seqParticipants_7, "SeqStateMachine_7_3");
//
//        //构建参数映射
//        //map<targetNode,map<targetField,sourceField>>
//        ////map<targetNode,map<field,sourceNode.input/output.field>>      目标字段必须位于对象第一层，不允许嵌套
//        Map<String, Map<String, String>> mapping = new HashMap<>();
//        Map<String, String> paramPassMap = new HashMap<>();
//        paramPassMap.put("custNo", "complexParamService.input.custNo");
//        paramPassMap.put("customerDto", "complexParamService.input.customerDto");
//        paramPassMap.put("code", "complexParamService.output.code");
//
//        mapping.put("paramPassService", paramPassMap);
//
//        SagaStateMachineGeneratorService.applyParamMapping(sm1_7, mapping);
//
//        File f1_7 = writeStateMachineToFile(sm1_7, "seq_state_machine_7_3");
//        System.out.println("顺序状态机生成: " + f1_7.getAbsolutePath());
    }
}
