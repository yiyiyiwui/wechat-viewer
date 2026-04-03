package com.wechatviewer.controller;

import java.io.File;
import java.net.URL;
import java.sql.*;
import java.util.ArrayList;
import java.util.List;

/**
 * 解析打印 decrypted 格式和数据（查看所有数据库下面有哪些表，还有2条表数据）
 */
public class SQLiteSchemaExtractor {

    public static void main(String[] args) {
        // 自动获取默认 decrypted 路径
        String rootDirPath = getDefaultDecryptedPath();

        if (rootDirPath == null || rootDirPath.isEmpty()) {
            System.err.println("❌ 未找到 'decrypted' 目录。");
            System.err.println("请确保以下任一路径存在：");
            System.err.println("  1. 项目根目录下的 ./decrypted");
            System.err.println("  2. resources/py/decrypted（仅开发环境有效）");
            return;
        }

        File rootDir = new File(rootDirPath);
        if (!rootDir.exists() || !rootDir.isDirectory()) {
            System.err.println("❌ 目录不存在: " + rootDirPath);
            return;
        }

        System.out.println("📁 使用 decrypted 路径: " + rootDir.getAbsolutePath());
        System.out.println();

        List<File> dbFiles = findAllDbFiles(rootDir);
        System.out.println("🔍 找到 " + dbFiles.size() + " 个 SQLite 数据库文件\n");

        for (File dbFile : dbFiles) {
            System.out.println("========================================");
            System.out.println("📄 数据库: " + dbFile.getAbsolutePath());
            System.out.println("----------------------------------------");
            extractSchema(dbFile.getAbsolutePath());
            System.out.println();
        }
    }

    /**
     * 获取默认 decrypted 路径：
     * 1. 优先使用项目根目录下的 ./decrypted（推荐）
     * 2. 其次尝试从 classpath 加载 /py/decrypted（仅适用于开发环境）
     */
    private static String getDefaultDecryptedPath() {
        // 方案1: 项目根目录下的 decrypted（最常用）
        File rootDecrypted = new File("decrypted");
        if (rootDecrypted.exists() && rootDecrypted.isDirectory()) {
            return rootDecrypted.getAbsolutePath();
        }

        // 方案2: 从 classpath 尝试加载（仅当在 IDE 中且 resources/py/decrypted 存在）
        try {
            URL url = SQLiteSchemaExtractor.class.getResource("/py/decrypted");
            if (url != null && "file".equals(url.getProtocol())) {
                File f = new File(url.toURI());
                if (f.exists() && f.isDirectory()) {
                    return f.getAbsolutePath();
                }
            }
        } catch (Exception ignored) {
            // 忽略异常（如 URI 语法错误、安全限制等）
        }

        return null;
    }

    // 递归查找所有 .db 文件
    private static List<File> findAllDbFiles(File dir) {
        List<File> dbFiles = new ArrayList<>();
        File[] files = dir.listFiles();
        if (files == null) return dbFiles;

        for (File file : files) {
            if (file.isDirectory()) {
                dbFiles.addAll(findAllDbFiles(file));
            } else if (file.getName().toLowerCase().endsWith(".db")) {
                String name = file.getName().toLowerCase();
                // 排除 SQLite 的临时文件
                if (!name.endsWith("-shm") && !name.endsWith("-wal")) {
                    dbFiles.add(file);
                }
            }
        }
        return dbFiles;
    }

    // 提取单个数据库的表结构 + 前2行数据
    private static void extractSchema(String dbPath) {
        String url = "jdbc:sqlite:" + dbPath;

        try (Connection conn = DriverManager.getConnection(url)) {
            String sqlTables = "SELECT name FROM sqlite_master WHERE type='table' ORDER BY name;";
            try (Statement stmt = conn.createStatement();
                 ResultSet rs = stmt.executeQuery(sqlTables)) {

                boolean hasTable = false;
                while (rs.next()) {
                    hasTable = true;
                    String tableName = rs.getString("name");
                    System.out.println("  📌 表: " + tableName);

                    // === 1. 获取字段信息 ===
                    String pragma = "PRAGMA table_info('" + tableName.replace("'", "''") + "');";
                    List<String> columnNames = new ArrayList<>();
                    try (Statement pragmaStmt = conn.createStatement();
                         ResultSet colRs = pragmaStmt.executeQuery(pragma)) {

                        boolean hasColumn = false;
                        while (colRs.next()) {
                            hasColumn = true;
                            int cid = colRs.getInt("cid");
                            String name = colRs.getString("name");
                            String type = colRs.getString("type");
                            int notnull = colRs.getInt("notnull");
                            String dfltValue = colRs.getString("dflt_value");
                            int pk = colRs.getInt("pk");

                            columnNames.add(name);

                            System.out.printf("      %d. %-20s | 类型: %-10s | NOT NULL: %s | 默认值: %s | 主键: %s%n",
                                    cid, name, type,
                                    notnull == 1 ? "是" : "否",
                                    dfltValue == null ? "无" : dfltValue,
                                    pk == 1 ? "是" : "否");
                        }
                        if (!hasColumn) {
                            System.out.println("      （无字段）");
                        }
                    }

                    // === 2. 查询前2行数据 ===
                    if (!columnNames.isEmpty()) {
                        System.out.println("      🔎 示例数据（前2行）:");
                        String selectSql = "SELECT * FROM \"" + tableName.replace("\"", "\"\"") + "\" LIMIT 2";
                        try (Statement dataStmt = conn.createStatement();
                             ResultSet dataRs = dataStmt.executeQuery(selectSql)) {

                            boolean hasData = false;
                            while (dataRs.next()) {
                                hasData = true;
                                StringBuilder row = new StringBuilder("        ");
                                for (String col : columnNames) {
                                    String value;
                                    try {
                                        Object obj = dataRs.getObject(col);
                                        if (obj == null) {
                                            value = "NULL";
                                        } else if (obj instanceof byte[]) {
                                            byte[] bytes = (byte[]) obj;
                                            value = "[BLOB: " + bytes.length + " bytes]";
                                        } else {
                                            value = obj.toString();
                                            if (value.length() > 50) {
                                                value = value.substring(0, 47) + "...";
                                            }
                                        }
                                    } catch (Exception e) {
                                        value = "[ERROR: " + e.getMessage() + "]";
                                    }
                                    row.append(col).append(": ").append(value).append(" | ");
                                }
                                if (row.length() > 8) {
                                    row.setLength(row.length() - 3);
                                }
//                                System.out.println(row.toString());
                            }
                            if (!hasData) {
                                System.out.println("        （无数据）");
                            }
                        } catch (SQLException e) {
                            System.out.println("        ❌ 无法读取数据: " + e.getMessage());
                        }
                    }
                    System.out.println();
                }

                if (!hasTable) {
                    System.out.println("  （无用户表）");
                }
            }
        } catch (SQLException e) {
            System.err.println("  ❌ 读取失败: " + e.getMessage());
        }
    }
}