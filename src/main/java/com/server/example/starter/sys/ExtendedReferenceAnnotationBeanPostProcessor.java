package com.server.example.starter.sys;

import com.alipay.sofa.boot.annotation.PlaceHolderAnnotationInvocationHandler.AnnotationWrapperBuilder;
import com.alipay.sofa.boot.annotation.PlaceHolderBinder;
import com.alipay.sofa.runtime.api.ServiceRuntimeException;
import com.alipay.sofa.runtime.api.annotation.SofaReference;
import com.alipay.sofa.runtime.api.binding.BindingType;
import com.alipay.sofa.runtime.log.SofaLogger;
import com.alipay.sofa.runtime.model.InterfaceMode;
import com.alipay.sofa.runtime.service.component.Reference;
import com.alipay.sofa.runtime.service.component.impl.ReferenceImpl;
import com.alipay.sofa.runtime.service.helper.ReferenceRegisterHelper;
import com.alipay.sofa.runtime.spi.binding.Binding;
import com.alipay.sofa.runtime.spi.binding.BindingAdapterFactory;
import com.alipay.sofa.runtime.spi.component.ComponentDefinitionInfo;
import com.alipay.sofa.runtime.spi.component.SofaRuntimeContext;
import com.alipay.sofa.runtime.spi.service.BindingConverter;
import com.alipay.sofa.runtime.spi.service.BindingConverterContext;
import com.alipay.sofa.runtime.spi.service.BindingConverterFactory;
import com.alipay.sofa.runtime.spring.ReferenceAnnotationBeanPostProcessor;
import org.springframework.beans.BeansException;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.PriorityOrdered;
import org.springframework.core.env.Environment;
import org.springframework.util.ReflectionUtils;

import java.lang.reflect.Modifier;

import static com.alipay.sofa.runtime.spi.component.ComponentDefinitionInfo.*;

/**
 * @author muhai
 * @version 1.0
 * @Class: ExtendedReferenceAnnotationBeanPostProcessor
 * @description: TODO
 * @date 2025/10/8 17:27
 */
public class ExtendedReferenceAnnotationBeanPostProcessor
        extends ReferenceAnnotationBeanPostProcessor{

    private final ConfigurableListableBeanFactory beanFactory;
    private final ApplicationContext applicationContext;
    private final SofaRuntimeContext sofaRuntimeContext;
    private final BindingAdapterFactory bindingAdapterFactory;
    private final BindingConverterFactory bindingConverterFactory;
    private final Environment environment;
    private final PlaceHolderBinder binder = new DefaultPlaceHolderBinder();

    public ExtendedReferenceAnnotationBeanPostProcessor(ApplicationContext applicationContext,
                                                        SofaRuntimeContext sofaRuntimeContext,
                                                        BindingAdapterFactory bindingAdapterFactory,
                                                        BindingConverterFactory bindingConverterFactory) {
        super(applicationContext, sofaRuntimeContext, bindingAdapterFactory, bindingConverterFactory);
        if (!(applicationContext instanceof ConfigurableApplicationContext)) {
            throw new IllegalArgumentException("ApplicationContext must be ConfigurableApplicationContext");
        }
        this.applicationContext = applicationContext;
        this.sofaRuntimeContext = sofaRuntimeContext;
        this.bindingAdapterFactory = bindingAdapterFactory;
        this.bindingConverterFactory = bindingConverterFactory;
        this.environment = applicationContext.getEnvironment();
        this.beanFactory = ((ConfigurableApplicationContext) applicationContext).getBeanFactory();
    }

    @Override
    public Object postProcessBeforeInitialization(Object bean, String beanName) throws BeansException {
        processSofaReferenceAndRegister(bean, beanName);
        return bean;
    }

    /**
     * 扫描 Bean 中的所有 @SofaReference 注解，创建代理并注册到 Spring。
     */
    private void processSofaReferenceAndRegister(final Object bean, String beanName) {
        final Class<?> beanClass = bean.getClass();

        // ---- 1处理字段注入 ----
        ReflectionUtils.doWithFields(beanClass, field -> {
            AnnotationWrapperBuilder<SofaReference> builder =
                    AnnotationWrapperBuilder.wrap(field.getAnnotation(SofaReference.class)).withBinder(binder);
            SofaReference sofaReferenceAnnotation = builder.build();
            if (sofaReferenceAnnotation == null) {
                return;
            }
            if (Modifier.isStatic(field.getModifiers())) {
                SofaLogger.warn("SofaReference annotation is not supported on static fields: {}", field);
                return;
            }

            Class<?> interfaceType = sofaReferenceAnnotation.interfaceType();
            if (interfaceType.equals(void.class)) {
                interfaceType = field.getType();
            }

            Object proxy = createAndRegisterReferenceProxy(
                    sofaReferenceAnnotation, interfaceType, beanClass, field.getName(), beanName);

            ReflectionUtils.makeAccessible(field);
            ReflectionUtils.setField(field, bean, proxy);

        }, field -> field.isAnnotationPresent(SofaReference.class));
    }

    /**
     * 创建 SofaReference 代理对象并注册到 Spring 容器。
     */
    private Object createAndRegisterReferenceProxy(SofaReference sofaReferenceAnnotation,
                                                   Class<?> interfaceType,
                                                   Class<?> beanClass,
                                                   String location,
                                                   String ownerBeanName) {
        Object proxy = createReferenceProxy(
                sofaReferenceAnnotation, interfaceType, beanClass, location, ownerBeanName);
        registerSofaReferenceBean(interfaceType, sofaReferenceAnnotation, proxy);
        return proxy;
    }

    /**
     * 将 SofaReference 创建的代理对象注册为 Spring Bean。
     */
    private void registerSofaReferenceBean(Class<?> interfaceType, SofaReference annotation, Object proxy) {
        String beanName = buildReferenceBeanName(interfaceType);
        if (!beanFactory.containsSingleton(beanName)) {
            beanFactory.registerSingleton(beanName, proxy);
            SofaLogger.info("Registered SofaReference proxy [{}] for type [{}]", beanName, interfaceType.getName());
        }
    }

    /**
     * 生成唯一 Bean 名称。
     */
    private String buildReferenceBeanName(Class<?> interfaceType) {
        String simpleName = interfaceType.getSimpleName();
        return Character.toLowerCase(simpleName.charAt(0)) + simpleName.substring(1);
    }

    /**
     * 拷贝原版 createReferenceProxy 并保持逻辑一致。
     */
    private Object createReferenceProxy(SofaReference sofaReferenceAnnotation,
                                        Class<?> interfaceType,
                                        Class<?> beanClass,
                                        String location,
                                        String beanName) {

        Reference reference = new ReferenceImpl(
                sofaReferenceAnnotation.uniqueId(), interfaceType,
                InterfaceMode.annotation, sofaReferenceAnnotation.jvmFirst());

        reference.setRequired(sofaReferenceAnnotation.required());

        BindingConverter bindingConverter = bindingConverterFactory
                .getBindingConverter(new BindingType(sofaReferenceAnnotation.binding().bindingType()));
        if (bindingConverter == null) {
            throw new ServiceRuntimeException("No BindingConverter found for bindingType: "
                    + sofaReferenceAnnotation.binding().bindingType());
        }

        BindingConverterContext bindingConverterContext = new BindingConverterContext();
        bindingConverterContext.setInBinding(true);
        bindingConverterContext.setApplicationContext(applicationContext);
        bindingConverterContext.setAppName(sofaRuntimeContext.getAppName());
        bindingConverterContext.setAppClassLoader(sofaRuntimeContext.getAppClassLoader());

        Binding binding = bindingConverter.convert(
                sofaReferenceAnnotation, sofaReferenceAnnotation.binding(), bindingConverterContext);

        reference.addBinding(binding);

        ComponentDefinitionInfo definitionInfo = new ComponentDefinitionInfo();
        definitionInfo.setInterfaceMode(InterfaceMode.annotation);
        definitionInfo.putInfo(LOCATION, location);
        definitionInfo.putInfo(BEAN_ID, beanName);
        definitionInfo.putInfo(BEAN_CLASS_NAME, beanClass.getCanonicalName());

        return ReferenceRegisterHelper.registerReference(reference, bindingAdapterFactory,
                sofaRuntimeContext, applicationContext, definitionInfo);
    }

    @Override
    public int getOrder() {
        return PriorityOrdered.HIGHEST_PRECEDENCE;
    }

    class DefaultPlaceHolderBinder implements PlaceHolderBinder {
        @Override
        public String bind(String text) {
            return environment.resolvePlaceholders(text);
        }
    }
}
