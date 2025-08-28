CREATE TABLE `s3c_trans_branch_flow_list`
(
    `id`             int(11) NOT NULL,
    `interface_name` varchar(100) CHARACTER SET utf8 COLLATE utf8_general_ci NULL DEFAULT NULL COMMENT '参与者服务接口名称',
    `method_name`    varchar(100) CHARACTER SET utf8 COLLATE utf8_general_ci NULL DEFAULT NULL COMMENT '调用方法名',
    `business_key`   varchar(255) CHARACTER SET utf8 COLLATE utf8_general_ci NULL DEFAULT NULL,
    `seq_num`        int(11) NULL DEFAULT NULL COMMENT '调用顺序号',
    `input_param`    json NULL,
    `output_param`   json NULL,
    `type`           char(20) CHARACTER SET utf8 COLLATE utf8_general_ci NULL DEFAULT NULL COMMENT 'FORWARD/REVERSE',
    `status`         char(2) CHARACTER SET utf8 COLLATE utf8_general_ci NULL DEFAULT NULL COMMENT 'SU/FA',
    `start_time`     datetime NULL DEFAULT NULL,
    `end_time`       datetime NULL DEFAULT NULL,
    PRIMARY KEY (`id`) USING BTREE
) ENGINE = InnoDB CHARACTER SET = utf8 COLLATE = utf8_general_ci ROW_FORMAT = Dynamic;