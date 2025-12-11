package com.server.example.starter.util;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.yaml.snakeyaml.tokens.ScalarToken;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.math.BigDecimal;
import java.util.*;
import java.util.stream.Collectors;

/**
 * @author muhai
 * @version 1.0
 * @Class: ReflectUtil
 * @description: TODO
 * @date 2025/10/9 10:51
 */
public class ReflectUtil {
    private static final Logger LOGGER = LoggerFactory.getLogger(ReflectUtil.class);

    private static final Set<Class> WRAPPRY_TYPES = Set.of(
            Byte.class, Short.class, Integer.class, Long.class,
            Float.class, Double.class, Character.class, Boolean.class,
            String.class
    );

    public static List<String> getMethodNames(Class<?> clazz, String methodName) {
        if (clazz != null && methodName != null) {
            Method[] methods = clazz.getDeclaredMethods();
            for (Method method : methods) {
                if (method.getName().equals(methodName)) {
                    return Arrays.asList(method.getParameterTypes()).stream()
                            .map(Class::getName).collect(Collectors.toList());
                }
            }
        }
        return null;
    }

    public static String getMethodNameByFuzzyMatch(Class clazz, String fuzzyName) {
        Method[] methods = clazz.getDeclaredMethods();

        return Arrays.asList(methods).stream()
                .filter(m -> {
                    if (m.getName().toLowerCase().contains(fuzzyName.toLowerCase())) {
                        return true;
                    }
                    return false;
                }).map(Method::getName).findFirst().orElse(null);
    }

    public static Map<String, Object> getBeanAllFieldsMap(Class clazz) {
        Map<String, Object> allFieldsMap = new HashMap<>();

        List<Field> fields = getFieldsNonRecursive(clazz);

        fields.stream().forEach(e -> {
            if (e.getType().isPrimitive()) {
                allFieldsMap.put(e.getName(), toWrapper(e.getType()));
            } else if (WRAPPRY_TYPES.contains(e.getType())) {
                allFieldsMap.put(e.getName(), e.getType());
            } else if (Collection.class.isAssignableFrom(e.getType())) {
                allFieldsMap.put(e.getName(), e.getType());
            } else if (Map.class.isAssignableFrom(e.getType())) {
                allFieldsMap.put(e.getName(), e.getType());
            } else if (e.getType().isArray()) {
                //暂不支持
            } else {//如果是java对象
                allFieldsMap.put(e.getName(), e.getType());
            }
        });

        return allFieldsMap;
    }


    private static List<Field> getFieldsNonRecursive(Class clazz) {
        List<Field> fields = new ArrayList<>();
        Class current = clazz;

        while (current != null && current != Object.class) {
            Field[] declaredFields = current.getDeclaredFields();
            fields.addAll(Arrays.asList(declaredFields));
            current = current.getSuperclass();

        }

        return fields;
    }

    public static List<String> getFieldTypeName(Class clazz) {
        List<String> typeNames = new ArrayList<>();
        if (clazz == null) return typeNames;

        for (Field field : clazz.getDeclaredFields()) {
            Class type = field.getType();
            typeNames.add(getWrapperOrTypeName(type));
        }
        return typeNames;
    }

    private static String getWrapperOrTypeName(Class type) {
        if (type.isPrimitive()) {
            if (type == int.class) return Integer.class.getName();
            if (type == long.class) return Long.class.getName();
            if (type == boolean.class) return Boolean.class.getName();
            if (type == byte.class) return Byte.class.getName();
            if (type == char.class) return Character.class.getName();
            if (type == double.class) return Double.class.getName();
            if (type == float.class) return Float.class.getName();
            if (type == short.class) return Short.class.getName();
            if (type == void.class) return Void.class.getName();
        }
        return type.getName();
    }


    private static final Map<Class, Class> PRIMITIVE_WRAPPER_MAP = new HashMap<>();

    static {
        PRIMITIVE_WRAPPER_MAP.put(int.class, Integer.class);
        PRIMITIVE_WRAPPER_MAP.put(long.class, Long.class);
        PRIMITIVE_WRAPPER_MAP.put(boolean.class, Boolean.class);
        PRIMITIVE_WRAPPER_MAP.put(byte.class, Byte.class);
        PRIMITIVE_WRAPPER_MAP.put(char.class, Character.class);
        PRIMITIVE_WRAPPER_MAP.put(double.class, Double.class);
        PRIMITIVE_WRAPPER_MAP.put(float.class, Float.class);
        PRIMITIVE_WRAPPER_MAP.put(short.class, Short.class);
        PRIMITIVE_WRAPPER_MAP.put(void.class, Void.class);
    }

    public static Class toWrapper(Class clazz) {
        if (clazz.isPrimitive()) {
            return PRIMITIVE_WRAPPER_MAP.get(clazz);
        }
        return clazz;
    }

    public static boolean isSimpleField(Class clazz) {
        if (clazz == null) return false;
        if (clazz.isPrimitive() || WRAPPRY_TYPES.contains(clazz)) {
            return true;
        }
        if (Collection.class.isAssignableFrom(clazz) || Map.class.isAssignableFrom(clazz)) {
            return true;
        }
        if (clazz.equals(Date.class)) return true;
        if (clazz.equals(BigDecimal.class)) return true;
        if (clazz.equals(Number.class)) return true;
        if (clazz.isEnum()) return true;
        if (clazz.equals(Character.class)) return true;
        return false;
    }

    /**
     * 获取类的所有字段，包括父类字段，并过滤掉无业务意义的字段
     *
     * @param clazz
     * @return
     */
    public static List<Field> getAllFields(Class clazz) {
        List<Field> fields = new ArrayList<>();
        if (clazz == null || clazz == Object.class) return fields;

        Deque<Class> classStack = new ArrayDeque<>();
        Class current = clazz;
        while (current != null && current != Object.class) {
            classStack.push(current);
            current = current.getSuperclass();
        }

        List<Class> ordered = new ArrayList<>();
        while (!classStack.isEmpty()) {
            ordered.add(classStack.pop());
        }

        for (Class cls : ordered) {
            Field[] declaredFields = cls.getDeclaredFields();
            for (Field field : declaredFields) {
                if ("serialVersionUID".equals(field.getName())) continue;
                if ("logger".equals(field.getName()) || "LOG".equals(field.getName())) continue;
                if (Modifier.isStatic(field.getModifiers())) continue;
                fields.add(field);
            }
        }
        return fields;
    }

    public static Map<String, Object> convertBeanToMap(Object obj) {
        ObjectMapper mapper = new ObjectMapper();
        return mapper.convertValue(obj, Map.class);
    }

    /**
     * 递归在对象层级中查找指定字段名的值
     *
     * @param args
     */
    public static Object getFieldValue(Object obj, String fieldName) {
        return getFieldValue(obj, fieldName, new HashSet<>());
    }

    private static Object getFieldValue(Object obj, String fieldName, Set<Object> visited) {
        if (obj == null || fieldName == null || fieldName.isEmpty()) return null;
        if (visited.contains(obj)) return null; //防止循环引用
        visited.add(obj);

        Class clazz = obj.getClass();

        while (clazz != null && clazz != Object.class) {
            for (Field field : clazz.getDeclaredFields()) {
                field.setAccessible(true);
                try {
                    if (field.getName().equals(fieldName)) {
                        return field.get(obj);
                    }
                } catch (IllegalAccessException e) {
                    LOGGER.error("获取字段值失败: {}", e.getMessage());
                    return null;
                }
            }
            clazz = clazz.getSuperclass();
        }

        clazz = obj.getClass();
        while (clazz != null && clazz != Object.class) {
            for (Field field : clazz.getDeclaredFields()) {
                field.setAccessible(true);
                try {
                    Object fieldValue = field.get(obj);
                    if (fieldValue != null && !isSimpleField(fieldValue.getClass())) {
                        Object result = getFieldValue(fieldValue, fieldName, visited);
                        if (result != null) {
                            return result;
                        }
                    }
                } catch (IllegalAccessException e) {
                    LOGGER.error("获取字段值失败: {}", e.getMessage());
                    return null;
                }
            }
            clazz = clazz.getSuperclass();
        }
        return null;
    }

    public static void main(String[] args) {
        List<String> methodNames = getMethodNames(ReflectUtil.class, "getMethodNames");
        System.out.println(methodNames);
    }
}
