package com.server.example.starter.sys;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * @author muhai
 * @version 1.0
 * @Class: ServiceNameManager
 * @description: TODO
 * @date 2025/10/8 15:41
 */
public class ServiceNameManager {
    // key: serviceName, value: 全限定类名
    private static final Map<String,Class> serviceNameMap = new ConcurrentHashMap<>(16);

    public static void registerService(String serviceName, Class serviceClass) {
        serviceNameMap.put(serviceName, serviceClass);
    }

    public static void registerService(Map<String, Class> map) {
        serviceNameMap.putAll(map);
    }

    public static Class getServiceClass(String serviceName) {
        return serviceNameMap.get(serviceName);
    }

    /**
     * 获取全部注册信息
     */
    public static Map<String, Class> getAll() {
        return serviceNameMap;
    }
}
