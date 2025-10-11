package com.server.example.starter.sys;

import com.alipay.sofa.runtime.spring.*;
import com.alipay.sofa.runtime.spi.binding.BindingAdapterFactory;
import com.alipay.sofa.runtime.spi.component.SofaRuntimeContext;
import com.alipay.sofa.runtime.spi.service.BindingConverterFactory;
import com.alipay.sofa.runtime.spring.bean.SofaParameterNameDiscoverer;
import org.springframework.beans.BeansException;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.beans.factory.support.AbstractAutowireCapableBeanFactory;
import org.springframework.context.ApplicationContext;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;

/**
 * @author muhai
 * @version 1.0
 * @Class: ExtendedRuntimeContextBeanFactoryPostProcessor
 * @description: TODO
 * @date 2025/10/8 17:42
 */
@Order(Ordered.HIGHEST_PRECEDENCE)
public class ExtendedRuntimeContextBeanFactoryPostProcessor extends RuntimeContextBeanFactoryPostProcessor {

    public ExtendedRuntimeContextBeanFactoryPostProcessor(
            ApplicationContext applicationContext,
            SofaRuntimeContext sofaRuntimeContext,
            BindingAdapterFactory bindingAdapterFactory,
            BindingConverterFactory bindingConverterFactory) {
        this.applicationContext = applicationContext;
        this.sofaRuntimeContext = sofaRuntimeContext;
        this.bindingAdapterFactory = bindingAdapterFactory;
        this.bindingConverterFactory = bindingConverterFactory;
    }

    @Override
    public void postProcessBeanFactory(ConfigurableListableBeanFactory beanFactory)
            throws BeansException {

        // 注册 SOFA 自身的 Processor
        beanFactory.addBeanPostProcessor(new SofaRuntimeAwareProcessor(sofaRuntimeContext.getSofaRuntimeManager()));
        beanFactory.addBeanPostProcessor(new ClientFactoryAnnotationBeanPostProcessor(sofaRuntimeContext.getClientFactory()));
        beanFactory.addBeanPostProcessor(new ExtendedReferenceAnnotationBeanPostProcessor(applicationContext, sofaRuntimeContext,
                bindingAdapterFactory, bindingConverterFactory));
        if (beanFactory instanceof AbstractAutowireCapableBeanFactory) {
            ((AbstractAutowireCapableBeanFactory) beanFactory)
                    .setParameterNameDiscoverer(new SofaParameterNameDiscoverer(applicationContext
                            .getEnvironment()));
        }
    }

    @Override
    public void setApplicationContext(ApplicationContext applicationContext) throws BeansException {
        super.setApplicationContext(applicationContext);
    }
}