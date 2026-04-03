package com.wechatviewer.controller;

import java.io.File;
import java.net.URL;
import java.sql.*;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * 搜索 decrypted 目录下所有 SQLite 数据库，查找包含特定关键词的表( 从这里搜索群名确定是哪张表 )
 */
public class SQLiteKeywordSearcher {

    // 要搜索的关键词（支持多个）
    private static final List<String> KEYWORDS = Arrays.asList(
        "下班我要第一个"
    );

    public static void main(String[] args) {
        String rootDirPath = getDefaultDecryptedPath();
        if (rootDirPath == null || rootDirPath.isEmpty()) {
            System.err.println("❌ 未找到 'decrypted' 目录。");
            return;
        }

        File rootDir = new File(rootDirPath);
        if (!rootDir.exists() || !rootDir.isDirectory()) {
            System.err.println("❌ 目录不存在: " + rootDirPath);
            return;
        }

        System.out.println("📁 使用 decrypted 路径: " + rootDir.getAbsolutePath());
        List<File> dbFiles = findAllDbFiles(rootDir);
        System.out.println("🔍 找到 " + dbFiles.size() + " 个 SQLite 数据库文件\n");

        System.out.println("🔎 开始搜索关键词: " + KEYWORDS + "\n");
        System.out.println("✅ 匹配结果:");

        boolean foundAny = false;
        for (File dbFile : dbFiles) {
            if (searchKeywordsInDatabase(dbFile)) {
                foundAny = true;
            }
        }

        if (!foundAny) {
            System.out.println("   （未找到任何匹配）");
        }
    }

    /**
     * 在单个数据库中搜索关键词
     * @return 是否找到至少一个匹配
     */
    private static boolean searchKeywordsInDatabase(File dbFile) {
        String dbPath = dbFile.getAbsolutePath();
        String url = "jdbc:sqlite:" + dbPath;

        boolean foundInThisDb = false;

        try (Connection conn = DriverManager.getConnection(url)) {
            // 获取所有用户表
            String sqlTables = "SELECT name FROM sqlite_master WHERE type='table' ORDER BY name;";
            try (Statement stmt = conn.createStatement();
                 ResultSet rs = stmt.executeQuery(sqlTables)) {

                while (rs.next()) {
                    String tableName = rs.getString("name");
                    if (shouldSkipTable(tableName)) continue;

                    // 获取该表的所有 TEXT 类型字段（只查文本列，提高效率）
                    List<String> textColumns = getTextColumns(conn, tableName);
                    if (textColumns.isEmpty()) continue;

                    // 构建 WHERE 条件：对每个关键词，在任意文本列中 LIKE 匹配
                    boolean tableMatched = false;
                    for (String keyword : KEYWORDS) {
                        if (searchKeywordInTable(conn, tableName, textColumns, keyword)) {
                            String shortName = getShortDbName(dbFile);
                            System.out.println("   📌 [" + shortName + "] 表: " + tableName + " → 包含关键词: \"" + keyword + "\"");
                            tableMatched = true;
                            foundInThisDb = true;
                        }
                    }
                }
            }
        } catch (SQLException e) {
            System.err.println("❌ 读取数据库失败: " + dbPath + " - " + e.getMessage());
        }

        return foundInThisDb;
    }

    /**
     * 获取表中所有 TEXT 类型的列名
     */
    private static List<String> getTextColumns(Connection conn, String tableName) throws SQLException {
        List<String> textCols = new ArrayList<>();
        String pragma = "PRAGMA table_info('" + tableName.replace("'", "''") + "');";
        try (Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery(pragma)) {
            while (rs.next()) {
                String name = rs.getString("name");
                String type = rs.getString("type");
                if (type != null && type.toUpperCase().contains("TEXT")) {
                    textCols.add(name);
                }
            }
        }
        return textCols;
    }

    /**
     * 在指定表的文本列中搜索某个关键词
     */
    private static boolean searchKeywordInTable(Connection conn, String tableName, List<String> textColumns, String keyword)
            throws SQLException {
        if (textColumns.isEmpty()) return false;

        // 构建 WHERE 子句：col1 LIKE ? OR col2 LIKE ? ...
        StringBuilder whereClause = new StringBuilder();
        for (int i = 0; i < textColumns.size(); i++) {
            if (i > 0) whereClause.append(" OR ");
            whereClause.append("\"").append(textColumns.get(i).replace("\"", "\"\"")).append("\" LIKE ?");
        }

        String sql = "SELECT 1 FROM \"" + tableName.replace("\"", "\"\"") + "\" WHERE " + whereClause + " LIMIT 1";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            for (int i = 0; i < textColumns.size(); i++) {
                ps.setString(i + 1, "%" + keyword + "%");
            }
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next(); // 只要有一行就说明存在
            }
        } catch (SQLException e) {
            // 忽略查询错误（如列不存在、加密等）
            return false;
        }
    }

    // ===== 工具方法 =====

    private static boolean shouldSkipTable(String tableName) {
        String lower = tableName.toLowerCase();
        return lower.startsWith("sqlite_")
                || lower.contains("_fts_")
                || lower.contains("fts_")
                || lower.contains("_content")
                || lower.contains("_docsize")
                || lower.contains("_segdir")
                || lower.contains("_segments")
                || lower.contains("delete");
    }

    private static String getShortDbName(File dbFile) {
        String path = dbFile.getAbsolutePath();
        String[] parts = path.split("[\\\\/]");
        if (parts.length >= 2) {
            return parts[parts.length - 2] + "/" + parts[parts.length - 1];
        }
        return dbFile.getName();
    }

    private static String getDefaultDecryptedPath() {
        File rootDecrypted = new File("decrypted");
        if (rootDecrypted.exists() && rootDecrypted.isDirectory()) {
            return rootDecrypted.getAbsolutePath();
        }
        try {
            URL url = SQLiteKeywordSearcher.class.getResource("/py/decrypted");
            if (url != null && "file".equals(url.getProtocol())) {
                File f = new File(url.toURI());
                if (f.exists() && f.isDirectory()) {
                    return f.getAbsolutePath();
                }
            }
        } catch (Exception ignored) {}
        return null;
    }

    private static List<File> findAllDbFiles(File dir) {
        List<File> dbFiles = new ArrayList<>();
        File[] files = dir.listFiles();
        if (files == null) return dbFiles;
        for (File file : files) {
            if (file.isDirectory()) {
                dbFiles.addAll(findAllDbFiles(file));
            } else if (file.getName().toLowerCase().endsWith(".db")) {
                String name = file.getName().toLowerCase();
                if (!name.endsWith("-shm") && !name.endsWith("-wal")) {
                    dbFiles.add(file);
                }
            }
        }
        return dbFiles;
    }
}