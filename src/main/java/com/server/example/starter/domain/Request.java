package com.server.example.starter.domain;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.HashMap;
import java.util.Map;

/**
 * @author muhai
 * @version 1.0
 * @Class: Request
 * @description: TODO
 * @date 2025/8/7 9:25
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class Request {
    private Map<String,Object> params = new HashMap<>(16);
}
