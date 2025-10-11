package com.server.example.starter.service;

import com.server.example.starter.properties.DtxSagaServerProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.core.io.support.ResourcePatternResolver;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.util.StreamUtils;

import javax.annotation.PostConstruct;
import javax.sql.DataSource;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * @author muhai
 * @version 2.0
 * @Class: TableInitializerService
 * @description: 数据库表自动初始化服务
 * 功能：在应用启动时自动检查并创建指定的数据库表
 * 支持：单个文件中的多个建表语句、目录中的多个SQL文件
 * @date 2025/8/27 18:40
 */
public class SagaTableInitializerService {
    private static final Logger logger = LoggerFactory.getLogger(SagaTableInitializerService.class);

    private static final ResourcePatternResolver resourceResolver = new PathMatchingResourcePatternResolver();

    private final DataSource dataSource;

    @Autowired(required = false)
    private JdbcTemplate jdbcTemplate;

    private DtxSagaServerProperties dtxSagaServerProperties;

    public SagaTableInitializerService(DataSource dataSource, DtxSagaServerProperties dtxSagaServerProperties) {
        this.dataSource = dataSource;
        this.dtxSagaServerProperties = dtxSagaServerProperties;
    }

    @PostConstruct
    public void initialize() {
        if (dtxSagaServerProperties == null || !dtxSagaServerProperties.isEnabled()){
            logger.info("SAGA事务组件未启用，跳过初始化数据库表");
            return;
        }

        String tablePath = "classpath*:tables/";
        logger.info("开始初始化SAGA事务控制表；表结构加载路径：" + tablePath);

        try {
            Map<String, String> tableSql = loadSqlFromPath(tablePath);
            if (tableSql.isEmpty()) {
                logger.info("No SQL table definitions found in path: {}", tablePath);
                return;
            }

            logger.info("Found {} table definitions to initialize", tableSql.size());

            try (Connection connection = dataSource.getConnection()) {
                int createdCount = 0;
                int existingCount = 0;

                // 按照表名排序，确保外键依赖的表先创建
                List<String> sortedTableNames = new ArrayList<>(tableSql.keySet());
                Collections.sort(sortedTableNames);

                for (String tableName : sortedTableNames) {
                    String createSql = tableSql.get(tableName);

                    if (!tableExists(connection, tableName)) {
                        logger.info("Table {} does not exist, creating...", tableName);
                        createTable(createSql);
                        createdCount++;
                        logger.info("Table {} created successfully", tableName);
                    } else {
                        logger.debug("Table {} already exists", tableName);
                        existingCount++;
                    }
                }

                logger.info("Table initialization completed: {} created, {} already existed",
                        createdCount, existingCount);
            }
        } catch (Exception e) {
            logger.error("Failed to initialize tables", e);
        }
    }

    private boolean tableExists(Connection connection, String tableName) {
        try {
            DatabaseMetaData metaData = connection.getMetaData();
            //改进表名匹配，考虑不同数据库的大小写敏感性
            ResultSet tables = metaData.getTables(null, null, tableName, new String[]{"TABLE"});
            boolean exists = tables.next();
            tables.close();
            return exists;
        } catch (Exception e) {
            logger.error("Error checking if table {} exists", tableName, e);
            return false;
        }
    }

    private void createTable(String createSql) {
        try {
            if (jdbcTemplate != null) {
                jdbcTemplate.execute(createSql);
            } else {
                try (Connection connection = dataSource.getConnection();
                     var statement = connection.createStatement()) {
                    statement.execute(createSql);
                }
            }
        } catch (Exception e) {
            logger.error("Failed to create table with SQL: {}", createSql, e);
            throw new RuntimeException("Failed to create table: " + e.getMessage(), e);
        }
    }

    /**
     * 从路径加载SQL，支持文件和目录
     */
    private Map<String, String> loadSqlFromPath(String path) {
        Map<String, String> tableSqlMap = new LinkedHashMap<>(); // 使用LinkedHashMap保持顺序

        try {
            if (isDirectoryPath(path)) {
                // 处理目录路径
                tableSqlMap.putAll(loadFromDirectory(path));
            } else {
                // 处理文件路径
                tableSqlMap.putAll(loadFromFile(path));
            }
        } catch (Exception e) {
            logger.error("Failed to load SQL from path: {}", path, e);
        }

        return tableSqlMap;
    }

    /**
     * 判断是否为目录路径
     */
    private boolean isDirectoryPath(String path) {
        return path.endsWith("/") || path.contains("*") || !path.toLowerCase().endsWith(".sql");
    }

    /**
     * 从单个文件加载SQL，支持文件中多个建表语句
     */
    private Map<String, String> loadFromFile(String filePath) {
        Map<String, String> tableSqlMap = new LinkedHashMap<>();

        try {
            Resource resource = resourceResolver.getResource(filePath);
            if (resource.exists()) {
                String content = StreamUtils.copyToString(resource.getInputStream(), StandardCharsets.UTF_8);

                // 使用改进的SQL分割方法，正确处理单个文件中的多个建表语句
                List<String> sqlStatements = splitSqlStatements(content);

                logger.debug("Found {} SQL statements in file: {}", sqlStatements.size(), filePath);

                for (String sql : sqlStatements) {
                    String tableName = extractTableName(sql);
                    if (tableName != null && !tableName.trim().isEmpty()) {
                        if (tableSqlMap.containsKey(tableName)) {
                            logger.warn("Duplicate table name '{}' found in file: {}", tableName, filePath);
                        }
                        tableSqlMap.put(tableName.trim(), sql.trim());
                        logger.debug("Extracted table: {} from SQL statement", tableName);
                    } else {
                        logger.debug("Skipping non-CREATE-TABLE statement: {}",
                                sql.length() > 50 ? sql.substring(0, 50) + "..." : sql);
                    }
                }

                logger.info("Loaded {} tables from file: {}", tableSqlMap.size(), filePath);
            } else {
                logger.warn("SQL file does not exist: {}", filePath);
            }
        } catch (IOException e) {
            logger.error("Failed to load SQL from file: {}", filePath, e);
        }

        return tableSqlMap;
    }

    /**
     * 从目录加载多个SQL文件
     */
    private Map<String, String> loadFromDirectory(String directoryPath) {
        Map<String, String> tableSqlMap = new LinkedHashMap<>();

        try {
            // 确保目录路径格式正确
            String searchPath = directoryPath.endsWith("/") ? directoryPath + "*.sql" : directoryPath + "/*.sql";

            Resource[] resources = resourceResolver.getResources(searchPath);
            logger.info("Found {} SQL files in directory: {}", resources.length, directoryPath);

            for (Resource resource : resources) {
                if (resource.exists() && resource.isReadable()) {
                    Map<String, String> fileTables = loadFromFile(resource.getURL().toString());
                    tableSqlMap.putAll(fileTables);
                }
            }
        } catch (IOException e) {
            logger.error("Failed to access directory: {}", directoryPath, e);
        }

        return tableSqlMap;
    }

    /**
     * 分割 SQL 文件中的建表语句，支持多行、注释、引号和转义
     */
    private List<String> splitSqlStatements(String content) {
        List<String> statements = new ArrayList<>();
        if (content == null || content.trim().isEmpty()) {
            return statements;
        }

        StringBuilder current = new StringBuilder();
        boolean inSingleQuote = false;
        boolean inDoubleQuote = false;
        boolean inBackQuote = false;
        boolean inLineComment = false;
        boolean inBlockComment = false;

        for (int i = 0; i < content.length(); i++) {
            char c = content.charAt(i);
            char next = i + 1 < content.length() ? content.charAt(i + 1) : '\0';

            // 转义字符处理
            if ((inSingleQuote || inDoubleQuote || inBackQuote) && c == '\\' && next != '\0') {
                current.append(c).append(next);
                i++;
                continue;
            }

            // 注释处理
            if (!inSingleQuote && !inDoubleQuote && !inBackQuote) {
                // 行注释
                if (!inLineComment && !inBlockComment && c == '-' && next == '-') {
                    inLineComment = true;
                    current.append(c);
                    continue;
                }
                // 块注释
                if (!inLineComment && !inBlockComment && c == '/' && next == '*') {
                    inBlockComment = true;
                    current.append(c);
                    continue;
                }
            }

            // 结束行注释
            if (inLineComment) {
                current.append(c);
                if (c == '\n') inLineComment = false;
                continue;
            }

            // 结束块注释
            if (inBlockComment) {
                current.append(c);
                if (c == '*' && next == '/') {
                    current.append(next);
                    inBlockComment = false;
                    i++;
                }
                continue;
            }

            // 引号处理
            if (!inDoubleQuote && !inBackQuote && c == '\'') {
                inSingleQuote = !inSingleQuote;
            } else if (!inSingleQuote && !inBackQuote && c == '"') {
                inDoubleQuote = !inDoubleQuote;
            } else if (!inSingleQuote && !inDoubleQuote && c == '`') {
                inBackQuote = !inBackQuote;
            }

            // 分号处理
            if (c == ';' && !inSingleQuote && !inDoubleQuote && !inBackQuote) {
                String stmt = current.toString().trim();
                if (!stmt.isEmpty() && stmt.toLowerCase().startsWith("create table")) {
                    statements.add(stmt);
                }
                current.setLength(0);
            } else {
                current.append(c);
            }
        }

        // 处理最后一条语句（如果没有分号结尾）
        String last = current.toString().trim();
        if (!last.isEmpty() && last.toLowerCase().startsWith("create table")) {
            statements.add(last);
        }

        return statements;
    }

    /**
     * 判断是否为建表语句
     */
    private boolean isTableCreationStatement(String sql) {
        if (sql == null || sql.trim().isEmpty()) {
            return false;
        }
        String lowerSql = sql.toLowerCase().trim();
        return lowerSql.startsWith("create table");
    }

    /**
     * 从SQL语句中提取表名
     */
    private String extractTableName(String sql) {
        String CREATE_TABLE_REGEX = "(?i)CREATE\\s+TABLE\\s+(IF\\s+NOT\\s+EXISTS\\s+)?([`\"\\[]?\\w+[`\"\\]]?(\\.\\w+)?)[\\s(]";
        Pattern CREATE_TABLE_PATTERN = Pattern.compile(CREATE_TABLE_REGEX);

        if (sql == null || sql.trim().isEmpty()) {
            return null;
        }

        Matcher matcher = CREATE_TABLE_PATTERN.matcher(sql);
        if (matcher.find()) {
            String fullName = matcher.group(2); // 获取匹配的表名部分
            // 如果是 db.table，取最后一段
            if (fullName.contains(".")) {
                fullName = fullName.substring(fullName.lastIndexOf('.') + 1);
            }
            // 去掉引号：` " [ ]
            fullName = fullName.replaceAll("[`\"\\[\\]]", "");
            return fullName.trim();
        }

        return null; // 没匹配到
    }
}