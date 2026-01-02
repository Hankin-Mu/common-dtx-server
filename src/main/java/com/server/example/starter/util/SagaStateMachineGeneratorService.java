package com.server.example.starter.util;

import com.alipay.sofa.common.utils.StringUtil;
import com.fasterxml.jackson.core.util.DefaultIndenter;
import com.fasterxml.jackson.core.util.DefaultPrettyPrinter;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.lang.reflect.*;
import java.math.BigDecimal;
import java.net.URL;
import java.nio.file.Paths;
import java.util.*;

/**
 * @author muhai
 * @version 2.2.2
 * @Class: SagaStateMachineGeneratorService
 * @description: 状态机生成器，v2.2.1 目标：
 * - Input 支持：顶层简单字段单独、顶层复杂对象按字段分组（group）呈现；
 * - ParameterTypes 顺序与 Input 中参数对应（简单字段按类型，复杂嵌套对象按类名作为单一参数）；
 * - 支持父类字段、Choice、Retry、补偿；
 * 支持非标准 SAGA 任务:
 *      正向顺序：所有节点
 *      反向补偿：仅包含有补偿方法的节点
 * @date 2025/10/16 (adjusted)
 */
public class SagaStateMachineGeneratorService {
    private static final Logger LOG = LoggerFactory.getLogger(SagaStateMachineGeneratorService.class);

    public static Map<String, Object> generateStateMachine(List<Participant> participants, String name) throws ClassNotFoundException {
        Objects.requireNonNull(participants, "participants 不能为空");
        if (participants.isEmpty()) throw new IllegalArgumentException("participants 不能为空列表");
        Objects.requireNonNull(name, "state machine name 不能为空");

        Map<String, Object> stateMachine = new LinkedHashMap<>();
        stateMachine.put("Name", name);
        stateMachine.put("Comment", "自动生成状态机（支持非标准 SAGA 节点）");
        stateMachine.put("StartState", participants.get(0).getServiceName());
        stateMachine.put("Version", "0.0.1");

        Map<String, StateNode> states = new LinkedHashMap<>();

        for (int i = 0; i < participants.size(); i++) {
            Participant p = participants.get(i);
            String stateName = p.getServiceName();
            String compensateStateName = "compensate" + capitalize(stateName);

            // ======================= 获取接口方法参数名 =======================
            String paramName = "arg0"; // 默认
            if (p.getServiceType() != null) {
                Method method = Arrays.stream(p.getServiceType().getDeclaredMethods())
                        .filter(m -> m.getName().equals(p.getServiceMethod()))
                        .findFirst().orElse(null);
                if (method != null && method.getParameterCount() > 0) {
                    paramName = method.getParameters()[0].getName();
                }
            }

            // ======================= 生成 Input 与 ParameterTypes =======================
            InputAndTypes it = convertDtoToInputAndTypesV3(p.getInputDtoType(), paramName);

            // Output
            Map<String, String> outputMap = buildOutputMap(stateName);

            Class serviceType = p.serviceType;

            // 正常节点
            StateNode normalStateNode = new StateNode(stateName)
                    .setType("ServiceTask")
                    .setServiceName(p.getServiceName())
                    .setServiceMethod(p.getServiceMethod())
                    .setInput(it.inputList)
                    .setOutput(outputMap)
                    .setStatus(buildStatusMapFromOutput(p.getServiceType(), p.getServiceMethod()))
                    .setParameterTypes(it.paramTypes)
                    .setCatch(Collections.singletonList(new CatchNode(Collections.singletonList("java.lang.Throwable"), "CompensationTrigger")));

            if (p.getServiceType() != null) {
                normalStateNode.setServiceType("genericInvoke").setActionClass(p.getServiceType().getName());
            }

            if (isCompensatable(p)) {
                normalStateNode.setCompensateState(compensateStateName);
            } else {
                // 自动生成默认补偿方法
                //normalStateNode.setCompensateState(compensateStateName);
                normalStateNode.setCompensateState(null); // 非标准 SAGA 节点，跳过反向补偿
            }

            if (p.getRetryNode() != null) normalStateNode.setRetry(p.getRetryNode());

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
            if (isCompensatable(p)) {
                String compensateMethod = p.getCompensateMethod();
                if (compensateMethod == null || compensateMethod.trim().isEmpty()) {
                    compensateMethod = findCompensateMethodName(serviceType, p.getServiceMethod());
                }
                StateNode compensateNode = new StateNode(compensateStateName)
                        .setType("ServiceTask")
                        .setServiceName(p.getServiceName())
                        .setServiceMethod(compensateMethod)
                        .setInput(it.inputList)
                        .setOutput(outputMap)
                        .setParameterTypes(it.paramTypes);

                if (!StringUtil.isEmpty(normalStateNode.serviceType)) {
                    compensateNode.setServiceType("genericInvoke");
                    compensateNode.setActionClass(normalStateNode.actionClass);
                }

                // 补偿节点继承 Retry 策略
                if (p.getRetryNode() != null) {
                    compensateNode.setRetry(p.getRetryNode());
                }

                states.put(compensateStateName, compensateNode);
            }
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

    /** 判断节点是否有补偿方法 */
    private static boolean isCompensatable(Participant p) {
        if (p == null) return false;
        if (!StringUtil.isEmpty(p.getCompensateMethod())) return true;
        if (p.getServiceType() == null || StringUtil.isEmpty(p.getServiceMethod())) return false;
        Method[] methods = p.getServiceType().getMethods();
        String expected = "compensate" + capitalize(p.getServiceMethod());
        for (Method m : methods) {
            if (m.getName().equalsIgnoreCase(expected)) return true;
        }
        for (Method m : methods) {
            if (m.getName().toLowerCase().contains("compensate")) return true;
        }
        return false;
    }

    /**
     * 自动查找补偿方法名：优先匹配 "compensate" + 原方法名；
     * 若找不到，则返回类中第一个包含 "compensate" 的方法；
     * 若仍找不到，则返回默认拼接的形式。
     */
    private static String findCompensateMethodName(Class<?> serviceClass, String originMethod) {
        if (serviceClass == null || StringUtil.isEmpty(originMethod)) {
            return "compensate" + StringUtil.capitalize(originMethod);
        }

        Method[] methods = serviceClass.getMethods();
        // 1. 优先匹配精准对应方法名（compensate + 原方法名）
        String expected = "compensate" + StringUtil.capitalize(originMethod);
        for (Method m : methods) {
            if (m.getName().equalsIgnoreCase(expected)) {
                return m.getName();
            }
        }

        // 2. 若找不到精准匹配，尝试匹配任意包含 compensate 的方法
        for (Method m : methods) {
            if (m.getName().toLowerCase().contains("compensate")) {
                return m.getName();
            }
        }

        // 3. 兜底默认拼接
        return expected;
    }


    /**
     * 将 DTO 或简单类型转换为 Saga 状态机定义的 Input / ParameterTypes。
     *
     * 说明：
     * - paramName 为空时，会自动使用 dtoClass 简化名的首字母小写形式（如 RequestA → requestA）
     */
    private static InputAndTypes convertDtoToInputAndTypesV3(Class<?> dtoClass, String paramName) {
        InputAndTypes result = new InputAndTypes();
        if (dtoClass == null) {
            return result;
        }

        // ⚙️ 若方法参数名为空，则使用类型名首字母小写作为变量名（RequestA → requestA）
        String actualParamName = (paramName != null && !paramName.isEmpty())
                ? paramName
                : lowerFirst(dtoClass.getSimpleName());

        if (isSimpleField(dtoClass)) {
            // 🔸简单类型 => 原逻辑
            String fieldPath = "$.[" + actualParamName + "]";
            result.inputList.add(fieldPath);
            result.paramTypes.add(ReflectUtil.getWrapperOrTypeName(dtoClass));
            return result;
        }

        // 🔹复杂对象（如 RequestA） => 嵌套结构生成
        result.paramTypes.add(dtoClass.getName());
        Map<String, Object> rootMap = buildInputMap(dtoClass, "$.[" + actualParamName + "]", actualParamName);
        result.inputList.add(rootMap);

        return result;
    }

    /**
     * 递归构造 Input 的嵌套结构映射
     */
    private static Map<String, Object> buildInputMap(Class<?> clazz, String pathPrefix, String objectName) {
        Map<String, Object> inputMap = new LinkedHashMap<>();

        for (Field field : getAllFields(clazz)) {
            field.setAccessible(true);
            String fieldName = field.getName();
            Class<?> fieldType = field.getType();

            String fullPath = pathPrefix + "." + fieldName;

            if (isSimpleField(fieldType)) {
                inputMap.put(fieldName, fullPath);
            } else if (Collection.class.isAssignableFrom(fieldType) || fieldType.isArray() || Map.class.isAssignableFrom(fieldType)) {
                inputMap.put(fieldName, fullPath);
            } else {
                Map<String, Object> nestedMap = buildInputMap(fieldType, fullPath, fieldName);
                inputMap.put(fieldName, nestedMap);
            }
        }

        return inputMap;
    }

    /**
     * 首字母小写
     */
    private static String lowerFirst(String name) {
        if (name == null || name.isEmpty()) return name;
        return Character.toLowerCase(name.charAt(0)) + name.substring(1);
    }

    /**
     * 保存 Input / ParameterTypes 对应结构
     */
    private static class InputAndTypes {
        List<Object> inputList = new ArrayList<>();    // 元素可以是 String 或 Map<String,List<String>>
        List<String> paramTypes = new ArrayList<>();   // 与 inputList 中参数实际顺序一致（注意 Map group 内会产生多条 paramTypes）
    }

    /**
     * 判断是否是基本类型 / 包装类型 / String / BigDecimal / Date / Enum / Number
     */
    private static boolean isSimpleField(Class<?> clazz) {
        if (clazz == null) return false;
        if (clazz.isPrimitive()) return true;
        if (clazz.equals(String.class)) return true;
        if (clazz.equals(BigDecimal.class)) return true;
        if (Number.class.isAssignableFrom(clazz)) return true;
        if (Date.class.isAssignableFrom(clazz)) return true;
        if (clazz.isEnum()) return true;
        if (clazz.equals(Boolean.class) || clazz.equals(Character.class)) return true;
        return false;
    }

    /**
     * 获取类的所有字段（包含父类字段），并过滤掉无业务意义字段
     */
    private static List<Field> getAllFields(Class<?> clazz) {
        List<Field> fields = new ArrayList<>();
        if (clazz == null || clazz == Object.class) return fields;

        // 先把父类的字段加到列表（父类字段顺序先），再加当前类字段
        Deque<Class<?>> stack = new ArrayDeque<>();
        Class<?> current = clazz;
        while (current != null && current != Object.class) {
            stack.push(current);
            current = current.getSuperclass();
        }
        // stack 中父类在底部，子类在顶部，pop 出来按从父类到子类
        List<Class<?>> ordered = new ArrayList<>();
        while (!stack.isEmpty()) ordered.add(stack.pop());

        for (Class<?> c : ordered) {
            for (Field f : c.getDeclaredFields()) {
                if ("serialVersionUID".equals(f.getName())) continue;
                if (Modifier.isStatic(f.getModifiers())) continue;
                fields.add(f);
            }
        }
        return fields;
    }

    private static Map<String, String> buildOutputMap(String stateName) {
        Map<String, String> output = new LinkedHashMap<>();
        output.put(stateName + "Result", "$.#root");
        return output;
    }

    private static Map<String, String> buildStatusMapFromOutput(Class clazz, String methodName) {
        Map<String, String> statusMap = new LinkedHashMap<>();
        if (clazz == null || StringUtil.isEmpty(methodName)) {
            LOG.info("buildStatusMapFromOutput 执行出错，class[{}],methodName[{}]", clazz, methodName);
            throw new RuntimeException("构建状态机，执行buildStatusMapFromOutput 执行出错");
        }

        Method[] methods = clazz.getMethods();

        Method method = Arrays.asList(methods).stream().filter(e -> {
            if (e.getName().equals(methodName)) {
                return true;
            }
            return false;
        }).findAny().orElse(null);

        if (method == null) {
            LOG.error("生成状态机定义文件出错，没有找到方法！！！");
            throw new RuntimeException("生成状态机定义文件出错，没有找到方法！！！");
        }

        Class respType = method.getReturnType();

        // 判断是简单类型还是复杂类型
        // 简单类型：#root == true / #root != true
        // 复杂类型：#root.fields['isSuccess'] == true / != true
        boolean isSimple = isSimpleField(respType);

        if (isSimple) {
            statusMap.put("$Exception{java.lang.Throwable}", "UN");
            statusMap.put("#root == true", "SU");
            statusMap.put("#root != true", "FA");
        } else {
            statusMap.put("#root.fields['isSuccess'] == true", "SU");
            statusMap.put("#root.fields['isSuccess'] != true", "FA");
            statusMap.put("$Exception{java.lang.Throwable}", "UN");
        }

        return statusMap;
    }

    private static String capitalize(String s) {
        if (s == null || s.isEmpty()) return s;
        return s.substring(0, 1).toUpperCase() + s.substring(1);
    }


    public static File writeStateMachineToFile(Map<String, Object> stateMachine, String fileName) throws Exception {
        ObjectMapper objectMapper = new ObjectMapper();
        // 自定义 PrettyPrinter：数组和对象都换行缩进
        DefaultPrettyPrinter prettyPrinter = new DefaultPrettyPrinter();
        prettyPrinter.indentArraysWith(DefaultIndenter.SYSTEM_LINEFEED_INSTANCE);
        prettyPrinter.indentObjectsWith(DefaultIndenter.SYSTEM_LINEFEED_INSTANCE);

        URL resourceUrl = SagaStateMachineGeneratorService.class.getClassLoader().getResource("");
        if (resourceUrl == null) throw new RuntimeException("无法定位资源目录");
        File classesDir = Paths.get(resourceUrl.toURI()).toFile();
        File projectRoot = classesDir.getParentFile().getParentFile();
        File resourceDir = new File(projectRoot, "src/main/resources/statelang");
        if (!resourceDir.exists() && !resourceDir.mkdirs()) {
            throw new RuntimeException("无法创建目录: " + resourceDir.getAbsolutePath());
        }
        File outputFile = new File(resourceDir, fileName + ".json");

        // 使用自定义 PrettyPrinter 输出
        objectMapper.writer(prettyPrinter).writeValue(outputFile, stateMachine);
        return outputFile;
    }

    // ===== ReflectUtil =====
    public static class ReflectUtil {

        // 改为 public，以便外层访问
        public static String getWrapperOrTypeName(Class<?> type) {
            if (type == null) return Object.class.getName();
            if (type.isPrimitive()) {
                if (type == boolean.class) return Boolean.class.getName();
                if (type == byte.class) return Byte.class.getName();
                if (type == char.class) return Character.class.getName();
                if (type == short.class) return Short.class.getName();
                if (type == int.class) return Integer.class.getName();
                if (type == long.class) return Long.class.getName();
                if (type == float.class) return Float.class.getName();
                if (type == double.class) return Double.class.getName();
                if (type == void.class) return Void.class.getName();
            }
            return type.getName();
        }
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
        //服务入参类型（这里是“参数 holder”类：例如包含 name, CoplRequest 的类；也可直接传入 CoplRequest）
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
        // 修改：Input 可以包含 String 和 Map，所以使用 List<Object>
        private List<Object> input;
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

        public StateNode setInput(List<Object> input) {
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

    /**
     * 生成状态机后，应用参数映射
     */
    public static void applyParamMapping(Map<String, Object> stateMachine, Map<String, Map<String, String>> mapping) {
        if (stateMachine == null || mapping == null || mapping.isEmpty()) return;

        Object statesObj = stateMachine.get("States");
        if (!(statesObj instanceof Map)) {
            throw new RuntimeException("stateMachine States 格式不正确");
        }
        Map<String, Object> states = (Map<String, Object>) statesObj;

        // 遍历每个目标节点映射
        for (Map.Entry<String, Map<String, String>> targetEntry : mapping.entrySet()) {
            String targetNodeName = targetEntry.getKey();
            Map<String, String> fieldMap = targetEntry.getValue();
            Object targetNodeObj = states.get(targetNodeName);
            if (!(targetNodeObj instanceof Map)) {
                throw new RuntimeException("目标节点不存在: " + targetNodeName);
            }
            Map<String, Object> targetNode = (Map<String, Object>) targetNodeObj;

            // 获取目标节点 Input
            Object inputObj = targetNode.get("Input");
            if (!(inputObj instanceof List)) {
                throw new RuntimeException("目标节点 Input 结构不正确: " + targetNodeName);
            }
            List<Object> inputList = (List<Object>) inputObj;

            for (Map.Entry<String, String> fieldMapping : fieldMap.entrySet()) {
                String targetField = fieldMapping.getKey();
                String sourceField = fieldMapping.getValue(); // 格式 sourceNode.input/output.field

                String[] parts = sourceField.split("\\.");
                if (parts.length != 3) {
                    throw new RuntimeException("sourceField 格式不合法：" + sourceField);
                }
                String sourceNodeName = parts[0];
                String sourceType = parts[1]; // input/output
                String sourceFieldName = parts[2];

                Object sourceNodeObj = states.get(sourceNodeName);
                if (!(sourceNodeObj instanceof Map)) {
                    throw new RuntimeException("源节点不存在: " + sourceNodeName);
                }
                Map<String, Object> sourceNode = (Map<String, Object>) sourceNodeObj;

                // 获取源字段值
                Object sourceValue = null;
                if ("input".equalsIgnoreCase(sourceType)) {
                    sourceValue = extractInputField(sourceNode, sourceFieldName);
                } else if ("output".equalsIgnoreCase(sourceType)) {
                    sourceValue = extractOutputField(sourceNode, sourceFieldName);
                } else {
                    throw new RuntimeException("sourceType 必须为 input 或 output: " + sourceType);
                }

                // 更新目标节点 Input
                boolean updated = updateTargetInput(inputList, targetField, sourceValue);
                if (!updated) {
                    throw new RuntimeException("目标字段不存在或无法更新: " + targetField + " in node " + targetNodeName);
                }
            }
        }
    }

    /**
     * 从节点 Input 中提取字段的值（仅支持一层）
     */
    private static Object extractInputField(Map<String, Object> node, String fieldName) {
        Object inputObj = node.get("Input");
        if (!(inputObj instanceof List)){
            return null;
        }
        List<Object> inputList = (List<Object>) inputObj;
        for (Object item : inputList) {
            if (item instanceof Map) {
                Map<String, Object> mapItem = (Map<String, Object>) item;
                if (mapItem.containsKey(fieldName)) {
                    return mapItem.get(fieldName);
                }
            } else if (item instanceof String) {
                // 简单类型 input
                if (fieldName.equals(item)) {
                    return item;
                }
            }
        }
        throw new RuntimeException("字段未找到: " + fieldName);
    }

    /**
     * 从节点 Output 中提取字段映射字符串（仅支持一层）
     */
    private static Object extractOutputField(Map<String, Object> node, String fieldName) {
        Object outputObj = node.get("Output");
        if (!(outputObj instanceof Map)){
            return null;
        }
        Map<String, String> outputMap = (Map<String, String>) outputObj;
        if (outputMap.containsKey(fieldName)){
            return outputMap.get(fieldName);
        }
        // 如果没有直接匹配字段，构造默认形式
        String stateId = (String) node.get("ServiceName");
        return "$.[" + stateId + "Result].fields['" + fieldName + "']";
    }

    /**
     * 更新目标节点 Input 的值（仅支持第一层字段）
     */
    private static boolean updateTargetInput(List<Object> inputList, String targetField, Object sourceValue) {
        for (int i = 0; i < inputList.size(); i++) {
            Object item = inputList.get(i);
            if (item instanceof Map) {
                Map<String, Object> mapItem = (Map<String, Object>) item;
                if (mapItem.containsKey(targetField)) {
                    mapItem.put(targetField, sourceValue);
                    return true;
                }
            } else if (item instanceof String) {
                // 简单类型 Input
                if (targetField.equals(item)) {
                    inputList.set(i, sourceValue);
                    return true;
                }
            }
        }
        return false;
    }
}