CREATE TABLE `dtx_state_machine_def`
(
    `id`               varchar(32) CHARACTER SET utf8 COLLATE utf8_general_ci  NOT NULL COMMENT 'id',
    `name`             varchar(255) CHARACTER SET utf8 COLLATE utf8_general_ci NOT NULL COMMENT 'name',
    `tenant_id`        varchar(32) CHARACTER SET utf8 COLLATE utf8_general_ci  NOT NULL COMMENT 'tenant id',
    `app_name`         varchar(32) CHARACTER SET utf8 COLLATE utf8_general_ci  NOT NULL COMMENT 'application name',
    `type`             varchar(20) CHARACTER SET utf8 COLLATE utf8_general_ci NULL DEFAULT NULL COMMENT 'state language type',
    `comment_`         varchar(255) CHARACTER SET utf8 COLLATE utf8_general_ci NULL DEFAULT NULL COMMENT 'comment',
    `ver`              varchar(16) CHARACTER SET utf8 COLLATE utf8_general_ci  NOT NULL COMMENT 'version',
    `gmt_create`       datetime(3) NOT NULL COMMENT 'create time',
    `status`           varchar(2) CHARACTER SET utf8 COLLATE utf8_general_ci   NOT NULL COMMENT 'status(AC:active|IN:inactive)',
    `content`          longtext CHARACTER SET utf8 COLLATE utf8_general_ci NULL COMMENT 'content',
    `recover_strategy` varchar(16) CHARACTER SET utf8 COLLATE utf8_general_ci NULL DEFAULT NULL COMMENT 'transaction recover strategy(compensate|retry)',
    PRIMARY KEY (`id`) USING BTREE
) ENGINE = InnoDB CHARACTER SET = utf8 COLLATE = utf8_general_ci COMMENT = 'state machine definition' ROW_FORMAT = Dynamic;

CREATE TABLE `dtx_state_inst`
(
    `id`                       varchar(48) CHARACTER SET utf8 COLLATE utf8_general_ci  NOT NULL COMMENT 'id',
    `machine_inst_id`          varchar(128) CHARACTER SET utf8 COLLATE utf8_general_ci NOT NULL COMMENT 'state machine instance id',
    `name`                     varchar(255) CHARACTER SET utf8 COLLATE utf8_general_ci NOT NULL COMMENT 'state name',
    `type`                     varchar(20) CHARACTER SET utf8 COLLATE utf8_general_ci NULL DEFAULT NULL COMMENT 'state type',
    `service_name`             varchar(255) CHARACTER SET utf8 COLLATE utf8_general_ci NULL DEFAULT NULL COMMENT 'service name',
    `service_method`           varchar(255) CHARACTER SET utf8 COLLATE utf8_general_ci NULL DEFAULT NULL COMMENT 'method name',
    `service_type`             varchar(16) CHARACTER SET utf8 COLLATE utf8_general_ci NULL DEFAULT NULL COMMENT 'service type',
    `business_key`             varchar(48) CHARACTER SET utf8 COLLATE utf8_general_ci NULL DEFAULT NULL COMMENT 'business key',
    `state_id_compensated_for` varchar(50) CHARACTER SET utf8 COLLATE utf8_general_ci NULL DEFAULT NULL COMMENT 'state compensated for',
    `state_id_retried_for`     varchar(50) CHARACTER SET utf8 COLLATE utf8_general_ci NULL DEFAULT NULL COMMENT 'state retried for',
    `gmt_started`              datetime(3) NOT NULL COMMENT 'start time',
    `is_for_update`            tinyint(1) NULL DEFAULT NULL COMMENT 'is service for update',
    `input_params`             longtext CHARACTER SET utf8 COLLATE utf8_general_ci NULL COMMENT 'input parameters',
    `output_params`            longtext CHARACTER SET utf8 COLLATE utf8_general_ci NULL COMMENT 'output parameters',
    `status`                   varchar(2) CHARACTER SET utf8 COLLATE utf8_general_ci   NOT NULL COMMENT 'status(SU succeed|FA failed|UN unknown|SK skipped|RU running)',
    `excep`                    longblob NULL COMMENT 'exception',
    `gmt_end`                  datetime(3) NULL DEFAULT NULL COMMENT 'end time',
    PRIMARY KEY (`id`, `machine_inst_id`) USING BTREE
) ENGINE = InnoDB CHARACTER SET = utf8 COLLATE = utf8_general_ci COMMENT = 'state instance' ROW_FORMAT = Dynamic;


CREATE TABLE `dtx_state_machine_inst`
(
    `id`                  varchar(128) CHARACTER SET utf8 COLLATE utf8_general_ci NOT NULL COMMENT 'id',
    `machine_id`          varchar(32) CHARACTER SET utf8 COLLATE utf8_general_ci  NOT NULL COMMENT 'state machine definition id',
    `tenant_id`           varchar(32) CHARACTER SET utf8 COLLATE utf8_general_ci  NOT NULL COMMENT 'tenant id',
    `parent_id`           varchar(128) CHARACTER SET utf8 COLLATE utf8_general_ci NULL DEFAULT NULL COMMENT 'parent id',
    `gmt_started`         datetime(3) NOT NULL COMMENT 'start time',
    `business_key`        varchar(48) CHARACTER SET utf8 COLLATE utf8_general_ci NULL DEFAULT NULL COMMENT 'business key',
    `start_params`        longtext CHARACTER SET utf8 COLLATE utf8_general_ci NULL COMMENT 'start parameters',
    `gmt_end`             datetime(3) NULL DEFAULT NULL COMMENT 'end time',
    `excep`               longblob NULL COMMENT 'exception',
    `end_params`          longtext CHARACTER SET utf8 COLLATE utf8_general_ci NULL COMMENT 'end parameters',
    `status`              varchar(2) CHARACTER SET utf8 COLLATE utf8_general_ci NULL DEFAULT NULL COMMENT 'status(SU succeed|FA failed|UN unknown|SK skipped|RU running)',
    `compensation_status` varchar(2) CHARACTER SET utf8 COLLATE utf8_general_ci NULL DEFAULT NULL COMMENT 'compensation status(SU succeed|FA failed|UN unknown|SK skipped|RU running)',
    `is_running`          tinyint(1) NULL DEFAULT NULL COMMENT 'is running(0 no|1 yes)',
    `gmt_updated`         datetime(3) NOT NULL,
    PRIMARY KEY (`id`) USING BTREE,
    UNIQUE INDEX `unikey_buz_tenant`(`business_key`, `tenant_id`) USING BTREE
) ENGINE = InnoDB CHARACTER SET = utf8 COLLATE = utf8_general_ci COMMENT = 'state machine instance' ROW_FORMAT = Dynamic;

CREATE TABLE `servce_action_manager`
(
    `id`              bigint(20) NOT NULL AUTO_INCREMENT,
    `service_name`    varchar(100) CHARACTER SET utf8 COLLATE utf8_general_ci NULL DEFAULT NULL,
    `service_class`   varchar(255) CHARACTER SET utf8 COLLATE utf8_general_ci NULL DEFAULT NULL,
    `state_lang_name` varchar(100) CHARACTER SET utf8 COLLATE utf8_general_ci NULL DEFAULT NULL,
    `version`         char(10) CHARACTER SET utf8 COLLATE utf8_general_ci NULL DEFAULT NULL,
    `create_time`     datetime NOT NULL,
    `update_time`     datetime NOT NULL ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`) USING BTREE
) ENGINE = InnoDB AUTO_INCREMENT = 1 CHARACTER SET = utf8 COLLATE = utf8_general_ci ROW_FORMAT = Dynamic;