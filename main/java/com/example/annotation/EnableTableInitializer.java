package com.example.annotation;

import com.example.config.TableInitializerAutoConfiguration;
import org.springframework.context.annotation.Import;

/**
 * @author muhai
 * @version 1.0
 * @Class: EnableTableInitializer
 * @description: TODO
 * @date 2025/8/27 18:44
 */
import java.lang.annotation.*;

@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@Documented
@Import(TableInitializerAutoConfiguration.class)
public @interface EnableTableInitializer {
}