package com.server.example.starter.service;

import com.server.example.starter.domain.Result;

import java.util.Map;

/**
 * @author muhai
 * @version 1.0
 * @Class: SagaInvokeService
 * @description: TODO
 * @date 2025/8/12 19:42
 */
public interface SagaInvokeService {

    /**
     *
     * @param request  saga调用时需要的参数
     * @param clazz  发起saga调用的client端类
     * @return
     */
    Result executeSaga(Map<String,Object> request, String clazz);
}
