package com.server.example.starter.util;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * @author muhai
 * @version 1.0
 * @Class: SagaContextHolder
 * @description: TODO
 * @date 2025/12/10 15:00
 */
public class SagaContextHolder {
    private static final ThreadLocal<Map<String, Map<String,Object>>> SAGA_CTX = new ThreadLocal<>();

    // 绑定上下文（由拦截器完成）
    public static void bind(Map<String, Map<String,Object>> context) {
        SAGA_CTX.set(context);
    }

    // 清除上下文（避免内存泄漏）
    public static void clear() {
        SAGA_CTX.remove();
    }

    // 获取上下文 Map
    public static Map<String, Map<String,Object>> getContext() {
        return SAGA_CTX.get();
    }

    // 写入
    public static void put(String key, Map<String,Object> value) {
        Map<String, Map<String,Object>> map = SAGA_CTX.get();
        if (map != null) {
            map.put(key, value);
        }
    }

    // 读取
    @SuppressWarnings("unchecked")
    public static <T> T get(String key) {
        Map<String, Map<String,Object>> map = SAGA_CTX.get();
        return map == null ? null : (T) map.get(key);
    }
}
