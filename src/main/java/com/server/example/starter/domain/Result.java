package com.server.example.starter.domain;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;

/**
 * @author muhai
 * @version 1.0
 * @Class: Result
 * @description: TODO
 * @date 2025/8/7 9:13
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class Result<T> implements Serializable {
    private boolean isSuccess;

    private String msg;

    private String code;

    private T rt;

    @Override
    public String toString() {
        return "Result{" +
                "isSuccess=" + isSuccess +
                ", msg='" + (msg == null ? "" : msg) + '\'' +
                ", code='" + (code == null ? "" : code) + '\'' +
                ", rt=" + (rt == null ? "" : rt.toString()) +
                '}';
    }
}
