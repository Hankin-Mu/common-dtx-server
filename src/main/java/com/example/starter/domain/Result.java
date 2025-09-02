package com.example.starter.domain;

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

    public String toString(){
        StringBuilder builder = new StringBuilder();
        builder.append("isSuccess = "+isSuccess);
        builder.append("msg = "+msg);
        builder.append("code = "+code);
        builder.append("rt = "+ rt == null ? "" : rt.toString());

        return builder.toString();
    }
}
