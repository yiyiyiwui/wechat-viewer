package com.wechatviewer.controller;

import com.alibaba.excel.EasyExcel;
import com.alibaba.excel.write.builder.ExcelWriterBuilder;
import lombok.var;

import java.io.File;
import java.sql.*;
import java.util.*;

/**
 * 导出所有聊天记录到excel
 */

public class SQLiteToOneExcelPerTable {

    // 输出目录：resources/file（Maven/Gradle 项目会自动包含）
    private static final String OUTPUT_DIR = "src/main/resources/file";
    private static final String MASTER_FILE = OUTPUT_DIR + "/master.xlsx";

    private static final int MAX_CELL_LENGTH = 32760;
    private static final int BATCH_SIZE = 2000;

    // 主方法
    public static void main(String[] args) {
        String rootDir = "target/classes/py/decrypted";
        File decryptedRoot = new File(rootDir);

        if (!decryptedRoot.exists() || !decryptedRoot.isDirectory()) {
            System.err.println("❌ 解密目录不存在: " + decryptedRoot.getAbsolutePath());
            return;
        }

        // 确保输出目录存在
        new File(OUTPUT_DIR).mkdirs();

        List<File> dbFiles = findDbFiles(decryptedRoot);
        if (dbFiles.isEmpty()) {
            System.err.println("❌ 未找到任何 .db 文件");
            return;
        }
        System.out.println("🔍 找到 " + dbFiles.size() + " 个数据库文件");

        // 准备 master 表数据
        List<MasterRecord> masterRecords = new ArrayList<>();

        int sheetIndex = 1;
        for (File dbFile : dbFiles) {
            String relativePath = getRelativePath(decryptedRoot, dbFile);
            try (Connection conn = DriverManager.getConnection("jdbc:sqlite:" + dbFile.getAbsolutePath())) {
                DatabaseMetaData metaData = conn.getMetaData();
                ResultSet tables = metaData.getTables(null, null, null, new String[]{"TABLE"});

                while (tables.next()) {
                    String tableName = tables.getString("TABLE_NAME");
                    if (tableName == null ||
                            tableName.startsWith("sqlite_") ||
                            tableName.endsWith("_fts") ||
                            tableName.endsWith("_content")) {
                        continue;
                    }

                    String safeTableName = sanitizeSheetName(tableName);
                    String fileBaseName = String.format("S%04d_%s_%s",
                            sheetIndex++,
                            sanitizeFileName(dbFile.getName().replace(".db", "")),
                            safeTableName
                    );
                    String excelFileName = fileBaseName + ".xlsx";
                    String fullPath = OUTPUT_DIR + "/" + excelFileName;

                    System.out.println("📤 正在导出: " + excelFileName + " (" + relativePath + " / " + tableName + ")");

                    try {
                        List<String> columns = getTableColumns(conn, tableName);
                        if (columns.isEmpty()) {
                            System.out.println("   ⚠️ 跳过空表");
                            sheetIndex--;
                            continue;
                        }

                        // 清洗列名
                        List<String> safeColumns = columns.stream()
                                .map(SQLiteToOneExcelPerTable::sanitizeColumnName)
                                .collect(ArrayList::new, ArrayList::add, ArrayList::addAll);

                        long rowCount = writeTableToSingleExcel(fullPath, conn, tableName, safeColumns);
                        masterRecords.add(new MasterRecord(
                                sheetIndex - 1,
                                relativePath,
                                tableName,
                                (int) Math.min(rowCount, Integer.MAX_VALUE),
                                excelFileName
                        ));

                        System.out.println("   ✅ 导出完成，共 " + rowCount + " 行");
                    } catch (Exception e) {
                        System.err.println("   ❌ 导出失败: " + e.getMessage());
                        e.printStackTrace();
                    }
                }
            } catch (SQLException e) {
                System.err.println("❌ 连接数据库失败: " + dbFile.getName() + " - " + e.getMessage());
            }
        }

        // 写入 master.xlsx
        writeMasterExcel(MASTER_FILE, masterRecords);
        System.out.println("\n🎉 全部导出完成！共 " + masterRecords.size() + " 张表");
        System.out.println("📁 输出目录: " + new File(OUTPUT_DIR).getAbsolutePath());
    }

    // --- 工具方法 ---

    private static List<File> findDbFiles(File dir) {
        List<File> dbFiles = new ArrayList<>();
        Queue<File> queue = new LinkedList<>();
        queue.offer(dir);
        while (!queue.isEmpty()) {
            File current = queue.poll();
            if (current.isDirectory()) {
                File[] files = current.listFiles();
                if (files != null) {
                    for (File file : files) {
                        if (file.getName().endsWith(".db") && file.isFile()) {
                            dbFiles.add(file);
                        } else if (file.isDirectory()) {
                            queue.offer(file);
                        }
                    }
                }
            }
        }
        return dbFiles;
    }

    private static String getRelativePath(File base, File target) {
        return base.toURI().relativize(target.toURI()).getPath();
    }

    private static List<String> getTableColumns(Connection conn, String tableName) throws SQLException {
        List<String> columns = new ArrayList<>();
        try (ResultSet rs = conn.getMetaData().getColumns(null, null, tableName, null)) {
            while (rs.next()) {
                columns.add(rs.getString("COLUMN_NAME"));
            }
        }
        return columns;
    }

    // 写单表到独立 Excel
    private static long writeTableToSingleExcel(
            String filePath,
            Connection conn,
            String tableName,
            List<String> columns) throws SQLException {

        // 使用 EasyExcel 单独写入
        ExcelWriterBuilder builder = EasyExcel.write(filePath);
        var excelWriter = builder.build();
        var writeSheet = EasyExcel.writerSheet("Data").build();

        // 写标题
        excelWriter.write(Collections.singletonList(columns), writeSheet);

        long totalRows = 0;
        int offset = 0;

        while (true) {
            String sql = String.format(
                    "SELECT %s FROM `%s` LIMIT %d OFFSET %d",
                    String.join(", ", columns),
                    tableName,
                    BATCH_SIZE,
                    offset
            );

            try (PreparedStatement stmt = conn.prepareStatement(sql);
                 ResultSet rs = stmt.executeQuery()) {

                List<List<String>> batch = new ArrayList<>();
                boolean hasRow = false;

                while (rs.next()) {
                    hasRow = true;
                    List<String> row = new ArrayList<>();
                    for (String col : columns) {
                        Object obj = rs.getObject(col);
                        String val = (obj == null) ? "" : obj.toString();
                        if (val.length() > MAX_CELL_LENGTH) {
                            val = val.substring(0, MAX_CELL_LENGTH) + "…[TRUNCATED]";
                        }
                        row.add(val);
                    }
                    batch.add(row);
                }

                if (!hasRow) break;

                excelWriter.write(batch, writeSheet);
                totalRows += batch.size();
                offset += BATCH_SIZE;
            }
        }

        excelWriter.finish(); // ✅ 关键！每个文件单独 finish
        return totalRows;
    }

    // 写 master 索引表
    private static void writeMasterExcel(String masterPath, List<MasterRecord> records) {
        List<List<String>> data = new ArrayList<>();
        data.add(Arrays.asList("序号", "数据库路径", "表名", "行数", "对应文件名"));

        for (MasterRecord r : records) {
            data.add(Arrays.asList(
                    String.valueOf(r.index),
                    r.dbPath,
                    r.tableName,
                    String.valueOf(r.rowCount),
                    r.fileName
            ));
        }

        EasyExcel.write(masterPath)
                .sheet("索引表")
                .doWrite(data);
    }

    // --- 清洗工具 ---

    private static String sanitizeSheetName(String name) {
        if (name == null || name.isEmpty()) return "Table";
        String clean = name.replaceAll("[\\\\/\\?\\*\\[\\]]", "_");
        return clean.length() > 31 ? clean.substring(0, 31) : clean;
    }

    private static String sanitizeFileName(String name) {
        if (name == null) return "file";
        return name.replaceAll("[^a-zA-Z0-9_.\\-]", "_");
    }

    private static String sanitizeColumnName(String name) {
        if (name == null) return "NULL";
        StringBuilder sb = new StringBuilder();
        for (char c : name.toCharArray()) {
            if (c >= 32 || c == '\t' || c == '\n' || c == '\r') {
                sb.append(c);
            } else {
                sb.append('_');
            }
        }
        return sb.toString().trim();
    }

    // --- 内部记录类 ---
    private static class MasterRecord {
        final int index;
        final String dbPath;
        final String tableName;
        final int rowCount;
        final String fileName;

        MasterRecord(int index, String dbPath, String tableName, int rowCount, String fileName) {
            this.index = index;
            this.dbPath = dbPath;
            this.tableName = tableName;
            this.rowCount = rowCount;
            this.fileName = fileName;
        }
    }
}