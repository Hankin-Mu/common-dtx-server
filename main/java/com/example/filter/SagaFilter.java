package com.example.filter;

import com.alipay.sofa.rpc.context.RpcInternalContext;
import com.alipay.sofa.rpc.core.exception.SofaRpcException;
import com.alipay.sofa.rpc.core.request.SofaRequest;
import com.alipay.sofa.rpc.core.response.SofaResponse;
import com.alipay.sofa.rpc.ext.Extension;
import com.alipay.sofa.rpc.filter.AutoActive;
import com.alipay.sofa.rpc.filter.Filter;
import com.alipay.sofa.rpc.filter.FilterInvoker;
import com.common.SpringContextHolder;
import com.domain.AccountTransaction;
import com.mapper.TransactionMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;

/**
 * @author muhai
 * @version 1.0
 * @Class: SagaFilter
 * @description: TODO
 * @date 2025/8/3 20:36
 */
@Extension(value = ("sagaFilter"), order = 1)
@AutoActive(providerSide = true)
public class SagaFilter extends Filter {
    private static final Logger LOGGER = LoggerFactory.getLogger(SagaFilter.class);

    private TransactionMapper transactionDAO;

    private TransactionTemplate transactionTemplate;


    @Override
    public boolean needToLoad(FilterInvoker invoker) {
        // 这里可以添加逻辑判断是否需要加载该过滤器
        return true;
    }

    @Override
    public SofaResponse invoke(FilterInvoker invoker, SofaRequest request) throws SofaRpcException {
        LOGGER.info("开始执行SagaFilter！！！！");
        //只有接口明细含有saga 同时含有filter的才进入
        if(!request.getInterfaceName().contains("Saga") || !request.getInterfaceName().contains("Filter")){
            LOGGER.info("SagaFilter只处理Saga相关的请求,当前请求接口名: {}", request.getInterfaceName());
            return invoker.invoke(request); // 直接调用下一个过滤器或服务
        }

        String type = initArgs(request);//操作类型

        LOGGER.info("初始化bean完成，transactionDAO: {}, transactionTemplate: {}, type :{}", transactionDAO, transactionTemplate, type);

        LOGGER.info("开始执行事务处理逻辑");
        RpcInternalContext context = RpcInternalContext.getContext();
        // 只在 Provider 侧处理幂等/事务
        if (context.isProviderSide()) {
            String methodName = request.getMethodName();
            Object[] args = request.getMethodArgs();
            String businessKey = (String) args[0];
            String accountNo = (String) args[1];

            // 幂等 / 防悬挂控制
            AccountTransaction tx = transactionDAO.findTransaction(businessKey);

            // 根据方法区分是正向还是补偿
            boolean compensate = methodName.startsWith("compensate");


            if (!compensate && tx != null && AccountTransaction.Status.SUCCESS.name().equals(tx.getStatus())) {
                return buildResponse(true); // 幂等
            }
            if (compensate && tx != null && com.domain.AccountTransaction.Status.COMPENSATED.name().equals(tx.getStatus())) {
                return buildResponse(true);
            }

            // 事务执行模板
            return transactionTemplate.execute(status -> {
                try {
                    SofaResponse response = null;
                    // 正向逻辑
                    if (!compensate) {
                        if (tx != null && AccountTransaction.Status.SUCCESS.name().equals(tx.getStatus())) {
                            // 防悬挂: 如果之前补偿过,则直接返回成功
                            return buildResponse(true);
                        }

                        BigDecimal amount = (BigDecimal) args[2];
                        AccountTransaction newTx = new AccountTransaction();
                        newTx.setBusinessKey(businessKey);
                        newTx.setAccountNo(accountNo);
                        newTx.setAmount(amount);
                        newTx.setType(type);
                        newTx.setStatus(AccountTransaction.Status.SUCCESS.name());
                        transactionDAO.addTransaction(newTx);

                        response = invoker.invoke(request); // 调用业务逻辑
                    } else {//反向逻辑
                        if (tx == null) {
                            // 防悬挂
                            AccountTransaction suspended = new AccountTransaction();
                            suspended.setBusinessKey(businessKey);
                            suspended.setAccountNo(accountNo);
                            suspended.setType(type);
                            suspended.setStatus(AccountTransaction.Status.COMPENSATED.name());
                            transactionDAO.addTransaction(suspended);
                        }

                        if (tx != null && com.domain.AccountTransaction.Status.COMPENSATED.name().equals(tx.getStatus())) {
                            // 幂等控制: 补偿已成功,直接返回成功
                            return buildResponse(true);
                        }

                        response = invoker.invoke(request); // 调用业务逻辑

                        tx.setStatus(AccountTransaction.Status.COMPENSATED.name());
                        transactionDAO.updateTransaction(tx);
                    }

                    return response;
                } catch (Throwable e) {
                    status.setRollbackOnly();
                    return buildResponse(false, e);
                }
            });
        } else {
            // Consumer 侧透传 SagaTxId
            return invoker.invoke(request);
        }
    }

    private SofaResponse buildResponse(Object data) {
        SofaResponse response = new SofaResponse();
        response.setAppResponse(data);
        return response;
    }

    private SofaResponse buildResponse(Object data, Throwable t) {
        SofaResponse response = new SofaResponse();
        response.setAppResponse(data);
        response.setErrorMsg(t.getMessage() != null ? t.getMessage() : "Unknown error");
        return response;
    }

    public String  initArgs(SofaRequest request) {
        String interfaceName = request.getInterfaceName();
        LOGGER.info("Initializing SagaFilter for interface: {}", interfaceName);


        if (interfaceName != null && interfaceName.contains("First")) {
            transactionDAO = (TransactionMapper) SpringContextHolder.getBean("accountTransactionMapper");
            transactionTemplate = (TransactionTemplate) SpringContextHolder.getBean("firstActionTransactionTemplate");
            return  AccountTransaction.Type.MINUS.name();
        } else if (interfaceName != null && interfaceName.contains("Second")) {
            transactionDAO = (TransactionMapper) SpringContextHolder.getBean("accountTransactionMapperB");
            transactionTemplate = (TransactionTemplate) SpringContextHolder.getBean("secondActionTransactionTemplate");
            return  AccountTransaction.Type.ADD.name();
        } else {
            LOGGER.info("Unsupported interface for SagaFilter: {}. Please check the interface name.");
        }
        return null;
    }
}
