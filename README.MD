1、封装功能
    1.1、提供工具类SagaStateMachineGeneratorService，在大模型生成代码时调用，
        用于生成SAGA状态机JSON文件；并将生成的JSON文件放置到资源路径下的statelang文件下
    1.2、封装SAGA事务发起方，事务处理逻辑
    1.3、sofaboot应用启动时，先启动DTX Server；然后再启动sofaboot本身
    1.4、在应用启动时，使用应用的数据源，自动创建SAGA需要的表

2、使用
    2.1、DAP平台
        2.1.1、在生成流程应用服务脚手架时集成dtx server starter
            <dependency>
                <groupId>com.example</groupId>
                <artifactId>dtx-saga-server-starter</artifactId>
                <version>0.0.1-SNAPSHOT</version>
            </dependency>
        2.1.2、在生成领域服务脚手架时，自动集成dtx client starter
            <dependency>
                <groupId>com.example</groupId>
                <artifactId>dtx-saga-client-starter</artifactId>
                <version>0.0.1-SNAPSHOT</version>
            </dependency>
    2.2、大模型代码工具
        2.2.1、流程应用服务：
            2.2.1.1、在自动生成代码时，在流程应用中自动集成starter，并主动调用工具类   
            <dependency>
                <groupId>com.example</groupId>
                <artifactId>dtx-saga-server-starter</artifactId>
                <version>0.0.1-SNAPSHOT</version>
            </dependency>
            2.2.1.2、在生成C订单的接口时，对于分布式事务部分，不用在继续编排而是直接调用，统一暴露的接口
            2.2.1.3、在生成C订单接口时，对于分布式事务部分的编排是，不在编排对应的“领域服务”，
                     而是直接调用SagaInvokeService.invoke方法
    2.3、设计&开发
        2.3.1、流程应用
            2.3.1.1、在项目application.properties中配置是否开启分布式事务，以及配置事务的模式
                方式1：s3c.dtx.saga.server.enable=true
                方式2：在主类上添加@EnableSagaServer注解
            2.3.1.2、配置DataSource,名称为datasource;配置TransactionTemplate的bean，名称为transactionTemplate
            2.3.1.3、配置DTX server的配置项s3c.dtx.saga.server=127.0.0.1（可选）
            2.3.1.4、日志配置(如果需要)：
            <logger name="com.example" level="DEBUG" additivity="false">
                <appender-ref ref="STDOUT" />
            </logger>
        2.3.2、领域服务
            2.3.2.1、在项目application.properties中配置是否开启分布式事务，以及配置事务的模式
                方式1：s3c.dtx.saga.client.enable=true
                方式2：在主类上添加@EnableSagaClient注解
            2.3.2.2、需要定义DataSource的bean(value="dataSource")，需要定义TransactionTemplate的bean(value="transactionTemplate")
            2.3.2.3、日志配置(如果需要)：
                <logger name="com.example" level="DEBUG" additivity="false">
                    <appender-ref ref="STDOUT" />
                </logger>
