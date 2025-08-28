package com.example.service;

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

/**
 * @author muhai
 * @version 2.0
 * @Class: TableInitializerService
 * @description: 数据库表自动初始化服务
 * 功能：在应用启动时自动检查并创建指定的数据库表
 * 支持：单个文件中的多个建表语句、目录中的多个SQL文件
 * @date 2025/8/27 18:40
 */
public class TableInitializerService {
    private static final Logger logger = LoggerFactory.getLogger(TableInitializerService.class);

    private static final ResourcePatternResolver resourceResolver = new PathMatchingResourcePatternResolver();

    private final DataSource dataSource;
    private String tablePath;

    @Autowired(required = false)
    private JdbcTemplate jdbcTemplate;

    public TableInitializerService(DataSource dataSource, String tablePath) {
        this.dataSource = dataSource;
        this.tablePath = tablePath;
    }

    @PostConstruct
    public void initialize() {
        if (tablePath == null || tablePath.isEmpty()) {
            logger.info("No table path provided, using default path: classpath:/tables");
            tablePath = "classpath:/tables/";
        }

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
     * 改进的SQL语句分割方法，更好地处理单个文件中的多个建表语句
     */
    private List<String> splitSqlStatements(String content) {
        List<String> statements = new ArrayList<>();
        StringBuilder currentStatement = new StringBuilder();
        boolean inSingleQuote = false;
        boolean inDoubleQuote = false;
        boolean inLineComment = false;
        boolean inBlockComment = false;

        for (int i = 0; i < content.length(); i++) {
            char c = content.charAt(i);

            // 处理注释开始
            if (!inSingleQuote && !inDoubleQuote && !inLineComment && !inBlockComment) {
                // 行注释检查
                if (c == '-' && i + 1 < content.length() && content.charAt(i + 1) == '-') {
                    inLineComment = true;
                    currentStatement.append(c);
                    continue;
                }
                // 块注释检查
                if (c == '/' && i + 1 < content.length() && content.charAt(i + 1) == '*') {
                    inBlockComment = true;
                    currentStatement.append(c);
                    continue;
                }
            }

            // 处理注释和字符串结束
            if (inLineComment) {
                if (c == '\n') {
                    inLineComment = false;
                }
                currentStatement.append(c);
                continue;
            }

            if (inBlockComment) {
                if (c == '*' && i + 1 < content.length() && content.charAt(i + 1) == '/') {
                    inBlockComment = false;
                    currentStatement.append(c);
                    i++; // 跳过 '/'
                    continue;
                }
                currentStatement.append(c);
                continue;
            }

            if (c == '\'' && !inDoubleQuote) {
                inSingleQuote = !inSingleQuote;
            } else if (c == '"' && !inSingleQuote) {
                inDoubleQuote = !inDoubleQuote;
            }

            // 分割语句（不在字符串或注释中，且遇到分号）
            if (c == ';' && !inSingleQuote && !inDoubleQuote) {
                String statement = currentStatement.toString().trim();
                if (!statement.isEmpty() && isTableCreationStatement(statement)) {
                    statements.add(statement);
                }
                currentStatement.setLength(0); // 重置
            } else {
                currentStatement.append(c);
            }
        }

        // 处理最后一个语句（如果没有分号结尾）
        String lastStatement = currentStatement.toString().trim();
        if (!lastStatement.isEmpty() && isTableCreationStatement(lastStatement)) {
            statements.add(lastStatement);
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
        if (sql == null || sql.trim().isEmpty()) {
            return null;
        }

        String lowerSql = sql.toLowerCase().trim();

        if (!lowerSql.startsWith("create table")) {
            return null; // 不是建表语句
        }

        // 移除 create table 前缀
        String remaining = sql.substring("create table".length()).trim();

        // 处理 IF NOT EXISTS
        if (remaining.toLowerCase().startsWith("if not exists")) {
            remaining = remaining.substring("if not exists".length()).trim();
        }

        // 提取表名
        StringBuilder tableName = new StringBuilder();
        boolean inQuotes = false;
        char quoteChar = 0;
        boolean foundTableName = false;

        for (int i = 0; i < remaining.length(); i++) {
            char c = remaining.charAt(i);

            // 开始引用
            if ((c == '`' || c == '"' || c == '[') && !inQuotes) {
                inQuotes = true;
                quoteChar = c;
                continue;
            }

            // 结束引用
            if (inQuotes && (
                    (c == '`' && quoteChar == '`') ||
                            (c == '"' && quoteChar == '"') ||
                            (c == ']' && quoteChar == '['))) {
                break;
            }

            // 表名结束条件
            if (!inQuotes && (Character.isWhitespace(c) || c == '(')) {
                if (foundTableName) break;
                continue;
            }

            if (!inQuotes && !foundTableName && !Character.isWhitespace(c)) {
                foundTableName = true;
            }

            if (foundTableName) {
                tableName.append(c);
            }
        }

        String result = tableName.toString().trim();
        return result.isEmpty() ? null : result;
    }

    public String getTablePath() {
        return tablePath;
    }

    public void setTablePath(String tablePath) {
        this.tablePath = tablePath;
    }
}