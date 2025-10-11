package com.server.example.starter.util;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;

/**
 * @author muhai
 * @version 1.0
 * @Class: ReflectUtil
 * @description: TODO
 * @date 2025/10/9 10:51
 */
public class ReflectUtil {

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

    public static void main(String[] args) {
        List<String> methodNames = getMethodNames(ReflectUtil.class, "getMethodNames");
        System.out.println(methodNames);
    }
}
