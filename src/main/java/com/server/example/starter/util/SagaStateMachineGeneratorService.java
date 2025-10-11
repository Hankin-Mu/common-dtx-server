package com.server.example.starter.util;

import com.alipay.dtx.common.util.CollectionUtil;
import com.alipay.sofa.common.utils.StringUtil;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.File;
import java.net.URL;
import java.nio.file.Paths;
import java.util.*;

/**
 * @author muhai
 * @version 1.9
 * @Class: SagaStateMachineGeneratorService
 * @description: 支持尾节点标记、动态Choice条件、单个Retry节点，并根据DTO字段自动生成Input/Output映射的状态机生成器
 * @date 2025/8/27
 */
public class SagaStateMachineGeneratorService {

    public static Map<String, Object> generateStateMachine(List<Participant> participants, String name) throws ClassNotFoundException {
        Objects.requireNonNull(participants, "participants 不能为空");
        if (participants.isEmpty()) throw new IllegalArgumentException("participants 不能为空列表");
        Objects.requireNonNull(name, "state machine name 不能为空");

        Map<String, Object> stateMachine = new LinkedHashMap<>();
        stateMachine.put("Name", name);
        stateMachine.put("Comment", "自动生成状态机");
        stateMachine.put("StartState", participants.get(0).getServiceName());
        stateMachine.put("Version", "0.0.1");

        Map<String, StateNode> states = new LinkedHashMap<>();

        for (int i = 0; i < participants.size(); i++) {
            Participant p = participants.get(i);
            String stateName = p.getServiceName();
            String compensateStateName = getCompensateStateName(stateName);

            // Input
            List<Map<String, Object>> inputList = convertDtoInputToListMap(p.getInputDtoType());
            // Output (直接使用 节点名+Result : $.#root)
            Map<String, String> outputMap = buildOutputMap(stateName);

            // 正常节点
            StateNode normalStateNode = new StateNode(stateName)
                    .setType("ServiceTask")
                    .setServiceName(p.getServiceName())
                    .setServiceMethod(p.getServiceMethod())
                    .setInput(inputList)
                    .setOutput(outputMap)
                    .setStatus(buildStatusMapFromOutput(outputMap))
                    // 与官方文档对齐：捕获所有 Throwable 触发补偿流
                    .setCatch(Collections.singletonList(
                            new CatchNode(Collections.singletonList("java.lang.Throwable"), "CompensationTrigger")
                    ));

            if (p.getServiceType() != null) {
                normalStateNode.setServiceType("genericInvoke");
                normalStateNode.setActionClass(p.getServiceType().getName());

                List<String> paramTypes = ReflectUtil.getMethodNames(Class.forName(normalStateNode.actionClass), normalStateNode.serviceMethod);
                if(CollectionUtil.isNotEmpty(paramTypes)) {
                    normalStateNode.setParameterTypes(paramTypes);
                }
            }

            if (p.getCompensateMethod() != null && !p.getCompensateMethod().trim().isEmpty()) {
                normalStateNode.setCompensateState(compensateStateName);
            } else {
                // 自动生成默认补偿方法
                normalStateNode.setCompensateState(compensateStateName);
            }

            // Retry 节点
            if (p.getRetryNode() != null) {
                normalStateNode.setRetry(p.getRetryNode());
            }

            // 路由
            if (p.isLastNode()) {
                normalStateNode.setNext("Succeed");
            } else if (p.getChoices() != null && !p.getChoices().isEmpty()) {
                // Choice 节点
                String choiceStateName = stateName + "_Choice";
                normalStateNode.setNext(choiceStateName);

                StateNode choiceNode = new StateNode(choiceStateName)
                        .setType("Choice")
                        .setDefault(p.getDefaultNext() != null ? p.getDefaultNext() : "Fail"); // 官方示例默认 Fail

                // Choice 表达式动态绑定到上一个节点输出
                List<ChoiceNode> adjustedChoices = new ArrayList<>();
                for (ChoiceNode c : p.getChoices()) {
                    adjustedChoices.add(new ChoiceNode(c.getSourceField(), c.getValue(), c.getNext(), stateName + "Result"));
                }
                choiceNode.setChoices(adjustedChoices);

                states.put(choiceStateName, choiceNode);
            } else {
                // 普通顺序节点
                if (i < participants.size() - 1) {
                    normalStateNode.setNext(participants.get(i + 1).getServiceName());
                } else {
                    normalStateNode.setNext("Succeed");
                }
            }

            states.put(stateName, normalStateNode);

            // 补偿节点：Input/Output 与正常节点保持一致
            String compensateMethod = p.getCompensateMethod();
            if (compensateMethod == null || compensateMethod.trim().isEmpty()) {
                compensateMethod = "compensate" + capitalize(p.getServiceMethod());
            }
            StateNode compensateNode = new StateNode(compensateStateName)
                    .setType("ServiceTask")
                    .setServiceName(p.getServiceName())
                    .setServiceMethod(compensateMethod)
                    .setInput(convertDtoInputToListMap(p.getInputDtoType()))
                    .setOutput(buildOutputMap(stateName));

            if (!StringUtil.isEmpty(normalStateNode.serviceType)) {
                compensateNode.setServiceType("genericInvoke");
                compensateNode.setActionClass(normalStateNode.actionClass);

                List<String> paramTypes = ReflectUtil.getMethodNames(Class.forName(compensateNode.actionClass), compensateNode.serviceMethod);
                if(CollectionUtil.isNotEmpty(paramTypes)) {
                    compensateNode.setParameterTypes(paramTypes);
                }
            }

            // 补偿节点继承 Retry 策略
            if (p.getRetryNode() != null) {
                compensateNode.setRetry(p.getRetryNode());
            }

            states.put(compensateStateName, compensateNode);
        }

        // 终态节点（与官方示例一致）
        states.put("CompensationTrigger", new StateNode("CompensationTrigger").setType("CompensationTrigger").setNext("Fail"));
        states.put("Succeed", new StateNode("Succeed").setType("Succeed"));
        states.put("Fail", new StateNode("Fail").setType("Fail").setErrorCode("NOT_FOUND").setMessage("not found"));

        Map<String, Object> statesMap = new LinkedHashMap<>();
        for (Map.Entry<String, StateNode> entry : states.entrySet()) {
            statesMap.put(entry.getKey(), entry.getValue().toMap());
        }
        stateMachine.put("States", statesMap);
        return stateMachine;
    }

    private static Map<String, String> buildStatusMapFromOutput(Map<String, String> outputMap) {
        Map<String, String> statusMap = new LinkedHashMap<>();
        if (outputMap == null || outputMap.isEmpty()) {
            // 没有输出，默认只捕获异常
            statusMap.put("$Exception{java.lang.Throwable}", "UN");
            return statusMap;
        }

        String outputKey = outputMap.keySet().iterator().next(); // 取第一个 Output key
        // 针对 success 字段判断
        statusMap.put("$.[" + outputKey + "][success] == true", "SU");
        statusMap.put("$.[" + outputKey + "][success] != true", "FA");
        // 捕获异常
        statusMap.put("$Exception{java.lang.Throwable}", "UN");

        return statusMap;
    }

    private static List<Map<String, Object>> convertDtoInputToListMap(Class<?> dtoType) {
        try {
            // 只保留 DTO 定义字段
            Map<String, Object> map = new LinkedHashMap<>();
            for (java.lang.reflect.Field field : dtoType.getDeclaredFields()) {
                map.put(field.getName(), "$.[" + field.getName() + "]");
            }
            return Collections.singletonList(map);
        } catch (Exception e) {
            throw new RuntimeException("DTO 输入转换失败: " + dtoType.getName(), e);
        }
    }

    // === 调整后的逻辑：统一输出为 { stateName + "Result" : "$.#root" }
    private static Map<String, String> buildOutputMap(String stateName) {
        Map<String, String> output = new LinkedHashMap<>();
        output.put(stateName + "Result", "$.#root");
        return output;
    }

    private static String getCompensateStateName(String stateName) {
        return "Compensate" + capitalize(stateName);
    }

    private static String capitalize(String s) {
        if (s == null || s.isEmpty()) return s;
        return s.substring(0, 1).toUpperCase() + s.substring(1);
    }

    public static File writeStateMachineToFile(Map<String, Object> stateMachine, String fileName) throws Exception {
        ObjectMapper objectMapper = new ObjectMapper();
        URL resourceUrl = SagaStateMachineGeneratorService.class.getClassLoader().getResource("");
        if (resourceUrl == null) throw new RuntimeException("无法定位资源目录");
        File classesDir = Paths.get(resourceUrl.toURI()).toFile();
        File projectRoot = classesDir.getParentFile().getParentFile();
        File resourceDir = new File(projectRoot, "src/main/resources/statelang");
        if (!resourceDir.exists() && !resourceDir.mkdirs()) {
            throw new RuntimeException("无法创建目录: " + resourceDir.getAbsolutePath());
        }
        File outputFile = new File(resourceDir, fileName + ".json");
        objectMapper.writerWithDefaultPrettyPrinter().writeValue(outputFile, stateMachine);
        return outputFile;
    }

    // ===== 改成 Builder 模式 =====
    public static class Participant {
        private final Class<?> serviceType;
        //服务名称
        private final String serviceName;
        //正向方法
        private final String serviceMethod;
        //反向方法
        private final String compensateMethod;
        private final String inputJson;
        //服务入参类型
        private final Class<?> inputDtoType;
        private final Class<?> outputDtoType;
        //条件分支
        private final List<ChoiceNode> choices;
        //默认流转的后续节点
        private final String defaultNext;
        //是否私户尾节点
        private final boolean isLastNode;
        //重试策略
        private final RetryNode retryNode;

        private Participant(Builder builder) {
            this.serviceType = builder.serviceType;
            this.serviceName = builder.serviceName;
            this.serviceMethod = builder.serviceMethod;
            this.compensateMethod = builder.compensateMethod;
            this.inputJson = builder.inputJson;
            this.inputDtoType = builder.inputDtoType;
            this.outputDtoType = builder.outputDtoType;
            this.choices = builder.choices;
            this.defaultNext = builder.defaultNext;
            this.isLastNode = builder.isLastNode;
            this.retryNode = builder.retryNode;
        }

        public static Builder builder(String serviceName, String serviceMethod, Class<?> inputDtoType) {
            return new Builder(serviceName, serviceMethod, inputDtoType);
        }

        public static Builder builder(Class<?> serviceType, String serviceMethod, Class<?> inputDtoType) {
            return new Builder(serviceType, serviceMethod, inputDtoType);
        }

        public static Builder builder() {
            return new Builder();
        }

        public static class Builder {
            private Class<?> serviceType;
            private String serviceName;
            private String serviceMethod;
            private Class<?> inputDtoType;
            private String compensateMethod;
            private String inputJson;
            private Class<?> outputDtoType;
            private List<ChoiceNode> choices;
            private String defaultNext;
            private boolean isLastNode;
            private RetryNode retryNode;

            public Builder(String serviceName, String serviceMethod, Class<?> inputDtoType) {
                this.serviceName = Objects.requireNonNull(serviceName, "serviceName 不能为空");
                this.serviceMethod = Objects.requireNonNull(serviceMethod, "serviceMethod 不能为空");
                this.inputDtoType = Objects.requireNonNull(inputDtoType, "inputDtoType 不能为空");
            }

            public Builder(Class<?> serviceType, String serviceMethod, Class<?> inputDtoType) {
                this.serviceType = Objects.requireNonNull(serviceType, "serviceType 不能为空");
                this.serviceMethod = Objects.requireNonNull(serviceMethod, "serviceMethod 不能为空");
                this.inputDtoType = Objects.requireNonNull(inputDtoType, "inputDtoType 不能为空");
            }

            public Builder() {

            }

            public Builder serviceType(Class<?> serviceType) {
                this.serviceType = serviceType;
                return this;
            }

            public Builder serviceName(String serviceName) {
                this.serviceName = serviceName;
                return this;
            }

            public Builder serviceMethod(String serviceMethod) {
                this.serviceMethod = serviceMethod;
                return this;
            }

            public Builder inputDtoType(Class<?> inputDtoType) {
                this.inputDtoType = inputDtoType;
                return this;
            }

            public Builder compensateMethod(String compensateMethod) {
                this.compensateMethod = compensateMethod;
                return this;
            }

            public Builder inputJson(String inputJson) {
                this.inputJson = inputJson;
                return this;
            }

            public Builder outputDtoType(Class<?> outputDtoType) {
                this.outputDtoType = outputDtoType;
                return this;
            }

            public Builder choices(List<ChoiceNode> choices) {
                this.choices = choices;
                return this;
            }

            public Builder defaultNext(String defaultNext) {
                this.defaultNext = defaultNext;
                return this;
            }

            public Builder isLastNode(boolean isLastNode) {
                this.isLastNode = isLastNode;
                return this;
            }

            public Builder retryNode(RetryNode retryNode) {
                this.retryNode = retryNode;
                return this;
            }

            public Participant build() {
                return new Participant(this);
            }
        }

        // ====== getters ======
        public Class<?> getServiceType() {
            return serviceType;
        }

        public String getServiceName() {
            if (serviceName == null || serviceName.trim().isEmpty()) {
                if (serviceType == null) {
                    throw new IllegalArgumentException("serviceName 和 serviceType 不能同时为空");
                }
                String simpleName = serviceType.getSimpleName();
                return Character.toLowerCase(simpleName.charAt(0)) + simpleName.substring(1);
            }

            return serviceName;
        }

        public String getServiceMethod() {
            return serviceMethod;
        }

        public String getCompensateMethod() {
            return compensateMethod;
        }

        public String getInputJson() {
            return inputJson;
        }

        public Class<?> getInputDtoType() {
            return inputDtoType;
        }

        public Class<?> getOutputDtoType() {
            return outputDtoType;
        }

        public List<ChoiceNode> getChoices() {
            return choices;
        }

        public String getDefaultNext() {
            return defaultNext;
        }

        public boolean isLastNode() {
            return isLastNode;
        }

        public RetryNode getRetryNode() {
            return retryNode;
        }
    }


    // ===== StateNode, RetryNode, CatchNode, ChoiceNode 与之前相同 =====
    private static class StateNode {
        private String stateId;
        private String type;
        private String serviceType;
        private String actionClass;
        private String serviceName;
        private String serviceMethod;
        private String compensateState;
        private List<Map<String, Object>> input;
        private Map<String, String> output;
        private Map<String, String> status;
        private List<CatchNode> catchNodes;
        private String next;
        private List<ChoiceNode> choices;
        private String defaultNext;
        private String errorCode;
        private String message;
        private RetryNode retryNode;
        private List<String> parameterTypes;

        public StateNode(String stateId) {
            this.stateId = stateId;
        }

        public StateNode setType(String type) {
            this.type = type;
            return this;
        }

        public StateNode setActionClass(String actionClass) {
            this.actionClass = actionClass;
            return this;
        }

        public StateNode setServiceName(String serviceName) {
            this.serviceName = serviceName;
            return this;
        }

        public StateNode setServiceMethod(String serviceMethod) {
            this.serviceMethod = serviceMethod;
            return this;
        }

        public StateNode setCompensateState(String compensateState) {
            this.compensateState = compensateState;
            return this;
        }

        public StateNode setInput(List<Map<String, Object>> input) {
            this.input = input;
            return this;
        }

        public StateNode setOutput(Map<String, String> output) {
            this.output = output;
            return this;
        }

        public StateNode setStatus(Map<String, String> status) {
            this.status = status;
            return this;
        }

        public StateNode setCatch(List<CatchNode> catchNodes) {
            this.catchNodes = catchNodes;
            return this;
        }

        public StateNode setNext(String next) {
            this.next = next;
            return this;
        }

        public StateNode setChoices(List<ChoiceNode> choices) {
            this.choices = choices;
            return this;
        }

        public StateNode setDefault(String defaultNext) {
            this.defaultNext = defaultNext;
            return this;
        }

        public StateNode setErrorCode(String errorCode) {
            this.errorCode = errorCode;
            return this;
        }

        public StateNode setMessage(String message) {
            this.message = message;
            return this;
        }

        public StateNode setRetry(RetryNode retryNode) {
            this.retryNode = retryNode;
            return this;
        }

        public StateNode setServiceType(String serviceType) {
            this.serviceType = serviceType;
            return this;
        }

        public StateNode setParameterTypes(List<String> parameterTypes) {
            this.parameterTypes = parameterTypes;
            return this;
        }

        public Map<String, Object> toMap() {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("Type", type);
            if (serviceName != null) map.put("ServiceName", serviceName);
            if (serviceMethod != null) map.put("ServiceMethod", serviceMethod);
            if (compensateState != null) map.put("CompensateState", compensateState);
            if (input != null) map.put("Input", input);
            if (output != null) map.put("Output", output);
            if (status != null) map.put("Status", status);
            if (catchNodes != null) {
                List<Map<String, Object>> catchList = new ArrayList<>();
                for (CatchNode c : catchNodes) catchList.add(c.toMap());
                map.put("Catch", catchList);
            }
            if (next != null) map.put("Next", next);
            if (choices != null) {
                List<Map<String, Object>> choiceList = new ArrayList<>();
                for (ChoiceNode c : choices) choiceList.add(c.toMap());
                map.put("Choices", choiceList);
            }
            if (defaultNext != null) map.put("Default", defaultNext);
            if (errorCode != null) map.put("ErrorCode", errorCode);
            if (message != null) map.put("Message", message);

            if (retryNode != null) {
                Map<String, Object> retryMap = new LinkedHashMap<>();
                retryMap.put("IntervalSeconds", retryNode.getIntervalSeconds());
                retryMap.put("MaxAttempts", retryNode.getMaxAttempts());
                retryMap.put("BackoffRate", retryNode.getBackoffRate());
                map.put("Retry", Collections.singletonList(retryMap));
            }
            if (serviceType != null) map.put("ServiceType", serviceType);
            if (actionClass != null) map.put("ActionClass", actionClass);
            if (parameterTypes != null) map.put("ParameterTypes", parameterTypes);
            return map;
        }
    }

    public static class RetryNode {
        //初始重试间隔时间（单位：秒）
        private final int intervalSeconds;
        //最大重试次数
        private final int maxAttempts;
        //指数退避倍数   每次重试等待时间 = 上一次等待时间 × BackoffRate
        private final double backoffRate;

        public RetryNode(int intervalSeconds, int maxAttempts, double backoffRate) {
            this.intervalSeconds = intervalSeconds;
            this.maxAttempts = maxAttempts;
            this.backoffRate = backoffRate;
        }

        public int getIntervalSeconds() {
            return intervalSeconds;
        }

        public int getMaxAttempts() {
            return maxAttempts;
        }

        public double getBackoffRate() {
            return backoffRate;
        }
    }

    private static class CatchNode {
        private List<String> exceptions;
        private String next;

        public CatchNode(List<String> exceptions, String next) {
            this.exceptions = exceptions;
            this.next = next;
        }

        public Map<String, Object> toMap() {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("Exceptions", exceptions);
            map.put("Next", next);
            return map;
        }
    }

    public static class ChoiceNode {
        private String sourceField; // 上一步DTO字段
        private String value;       // 判断值（字符串会自动加引号；布尔/数字/null 不加）
        private String next;
        private String parentOutputParam; // 上一步输出Param

        public ChoiceNode(String sourceField, String value, String next, String parentOutputParam) {
            this.sourceField = sourceField;
            this.value = value;
            this.next = next;
            this.parentOutputParam = parentOutputParam;
        }

        public ChoiceNode(String value, String next, String parentOutputParam) {
            this.value = value;
            this.next = next;
            this.parentOutputParam = parentOutputParam;
        }

        public String getSourceField() {
            return sourceField;
        }

        public String getValue() {
            return value;
        }

        public String getNext() {
            return next;
        }

        public Map<String, Object> toMap() {
            Map<String, Object> map = new LinkedHashMap<>();
            // 与官方示例一致：Choice.Expression 不加 "$."
            // 例："[reduceInventoryResult] == true" 或 "[fooResult].success == 1"
            String rhs = quoteIfNeeded(value);
            String expr;
            if (sourceField != null && !sourceField.isEmpty()) {
                expr = "$.[" + parentOutputParam + "][" + sourceField + "] == " + rhs;
            } else {
                expr = "$.[" + parentOutputParam + "] == " + rhs;
            }
            map.put("Expression", expr);
            map.put("Next", next);
            return map;
        }

        // 字符串自动加引号；布尔/数字/null 不加
        private String quoteIfNeeded(String v) {
            if (v == null) return "null";
            String s = v.trim();
            if ("true".equalsIgnoreCase(s) || "false".equalsIgnoreCase(s) || "null".equalsIgnoreCase(s)) return s;
            // 数字（整数/小数/科学计数法）
            if (s.matches("[+-]?\\d+(\\.\\d+)?([eE][+-]?\\d+)?")) return s;
            // 已经是字符串字面量（含首尾引号）
            if ((s.startsWith("\"") && s.endsWith("\"")) || (s.startsWith("'") && s.endsWith("'"))) return s;
            // 默认按字符串处理
            return "'" + s.replace("'", "\\'") + "'";
        }
    }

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
        public boolean doB(String param1,String param2,Map<String,String> param3) {
            return false;
        }
    }

    // ===== main 测试 =====
    public static void main(String[] args) throws Exception {
        // ==== 示例1：顺序节点 A->B->C->D->E，E 为尾节点 ====
        List<Participant> seqParticipants = Arrays.asList(
                Participant.builder("A", "doA", FooInputDTO.class).build(),
                Participant.builder("B", "doB", FooInputDTO.class).build(),
                Participant.builder("C", "doC", FooInputDTO.class).build(),
                Participant.builder("D", "doD", FooInputDTO.class).build(),
                Participant.builder("E", "doE", FooInputDTO.class).isLastNode(true).build()
        );
        Map<String, Object> sm1 = generateStateMachine(seqParticipants, "SeqStateMachine");
        File f1 = writeStateMachineToFile(sm1, "seq_state_machine");
        System.out.println("顺序状态机生成: " + f1.getAbsolutePath());

        String fooJson = "{ \"fooInput\":\"$.[a]\", \"throwException\":null, \"sleepTime\":null }";
        String barJson = "{ \"barInput\":\"$.[fooResult]\", \"throwException\":null, \"sleepTime\":null }";


        // ==== 示例1：顺序节点 A->B->C->D->E，E 为尾节点 ====  方式2
        List<Participant> seqParticipants_2 = Arrays.asList(
                Participant.builder(ServiceA.class, "doA", FooInputDTO.class).build(),
                Participant.builder(ServiceB.class, "doB", FooInputDTO.class).build(),
                Participant.builder(FooInputDTO.class, "doC", FooInputDTO.class).build(),
                Participant.builder(FooInputDTO.class, "doD", FooInputDTO.class).build(),
                Participant.builder(FooInputDTO.class, "doE", FooInputDTO.class).isLastNode(true).build()
        );
        Map<String, Object> sm1_2 = generateStateMachine(seqParticipants_2, "SeqStateMachine_2");
        File f1_2 = writeStateMachineToFile(sm1_2, "seq_state_machine_2");
        System.out.println("顺序状态机生成: " + f1_2.getAbsolutePath());

        String fooJson_2 = "{ \"fooInput\":\"$.[a]\", \"throwException\":null, \"sleepTime\":null }";
        String barJson_2 = "{ \"barInput\":\"$.[fooResult]\", \"throwException\":null, \"sleepTime\":null }";


        // ==== 示例2：Choice 分支 ====
        //                        |--- B  -- B2  -- B3 -|
        //      A  --  choice   --                      |----END
        //                        |--- C  -- C2  -- C3 -|
        List<Participant> participants2 = Arrays.asList(
                Participant.builder("A", "doA", FooInputDTO.class)
                        .compensateMethod("compensateA")
                        .inputJson(fooJson)
                        .choices(Arrays.asList(
                                new ChoiceNode("code", "1", "B", "fooResult"),
                                new ChoiceNode("code", "2", "C", "fooResult")
                        ))
                        .defaultNext("Fail")
                        .build(),
                Participant.builder("B", "doB", BarInputDTO.class)
                        .compensateMethod("compensateB")
                        .inputJson(barJson)
                        .build(),
                Participant.builder("B2", "doB2", BarInputDTO.class)
                        .inputJson(barJson)
                        .build(),
                Participant.builder("B3", "doB3", BarInputDTO.class)
                        .inputJson(barJson)
                        .isLastNode(true)
                        .build(),
                Participant.builder("C", "doC", FooInputDTO.class).inputJson(fooJson).build(),
                Participant.builder("C2", "doC2", FooInputDTO.class).inputJson(fooJson).build(),
                Participant.builder("C3", "doC3", FooInputDTO.class)
                        .inputJson(fooJson)
                        .isLastNode(true)
                        .build()
        );

        Map<String, Object> stateMachine2 = generateStateMachine(participants2, "ChoiceStateMachine");
        File generatedFile2 = writeStateMachineToFile(stateMachine2, "saga_choice_machine");
        System.out.println("Saga状态机JSON已生成: " + generatedFile2.getAbsolutePath());

        // ==== 示例3：两步转账，布尔判断 ====
        List<Participant> participants3 = Arrays.asList(
                Participant.builder("firstSagaAction", "amountMinus", FooInputDTO.class)
                        //.serviceType(com.rpc.example.service.saga.service.FirstSagaAction.class)
                        .compensateMethod("compensateMinus")
                        .inputJson(fooJson)
                        .choices(Arrays.asList(
                                new ChoiceNode("true", "secondSagaAction", "amountMinusResult"),
                                new ChoiceNode("false", "CompensationTrigger", "amountMinusResult")
                        ))
                        .defaultNext("Fail")
                        .build(),
                Participant.builder("secondSagaAction", "amountAdd", BarInputDTO.class)
                        //.serviceType(com.web.example.service.saga.SecondSagaAction.class)2`2
                        .compensateMethod("compensateAdd")
                        .inputJson(barJson)
                        .choices(Arrays.asList(
                                new ChoiceNode("true", "Succeed", "amountAddResult"),
                                new ChoiceNode("false", "CompensationTrigger", "amountAddResult")
                        ))
                        .defaultNext("Fail")
                        .build()
        );

        Map<String, Object> stateMachine3 = generateStateMachine(participants3, "TransferStateMachine");
        File generatedFile3 = writeStateMachineToFile(stateMachine3, "transfer_generate_machine");
        System.out.println("Saga状态机JSON已生成: " + generatedFile3.getAbsolutePath());

        // ==== 示例4：I&O 测试 ====
        List<Participant> participants4 = Arrays.asList(
                Participant.builder("A", "doA", FooInputDTO.class).inputJson(fooJson).build(),
                Participant.builder("B", "doB", BarInputDTO.class).inputJson(barJson).build()
        );
        Map<String, Object> sm4 = generateStateMachine(participants4, "I&OTestStateMachine");
        File f4 = writeStateMachineToFile(sm4, "test_i&o_machine");
        System.out.println("状态机JSON生成: " + f4.getAbsolutePath());

        // ==== 示例5：顺序节点 serviceA -> serviceB，每个节点都带 Retry ====
        List<Participant> retryParticipants = Arrays.asList(
                Participant.builder("serviceA", "doServiceA", FooInputDTO.class)
                        .retryNode(new RetryNode(2, 3, 2.0)) // serviceA 重试策略：每 2 秒重试，最多 3 次，退避倍数 2.0
                        .build(),

                Participant.builder("serviceB", "doServiceB", BarInputDTO.class)
                        .retryNode(new RetryNode(1, 5, 1.5)) // serviceB 重试策略：每 1 秒重试，最多 5 次，退避倍数 1.5
                        .isLastNode(true) // 尾节点
                        .build()
        );

        Map<String, Object> retryStateMachine = generateStateMachine(retryParticipants, "RetrySequenceStateMachine");
        File retryFile = writeStateMachineToFile(retryStateMachine, "retry_sequence_machine");
        System.out.println("示例5 顺序节点 + 各自 Retry 状态机JSON已生成: " + retryFile.getAbsolutePath());

    }
}
