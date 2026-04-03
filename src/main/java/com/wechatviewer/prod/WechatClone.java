package com.wechatviewer.prod;

import javafx.application.Application;
import javafx.application.Platform;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.concurrent.Task;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Scene;
import javafx.scene.control.*;
import javafx.scene.effect.DropShadow;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.input.Clipboard;
import javafx.scene.input.ClipboardContent;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import javafx.scene.text.Text;
import javafx.stage.DirectoryChooser;
import javafx.stage.FileChooser;
import javafx.stage.Stage;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.logging.FileHandler;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.logging.SimpleFormatter;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * WeChat Viewer - 纯白色浅色主题最终完整版
 * 已修复 handleExport 和 exportChat 爆红问题
 */
public class WechatClone extends Application {

    private static final int LOCAL_TYPE_TEXT   = 1;
    private static final int LOCAL_TYPE_IMAGE  = 3;
    private static final int LOCAL_TYPE_SYSTEM = 10000;
    private static final int WCDB_CT_TEXT      = 0;

    private static final Logger LOG = Logger.getLogger("WechatViewer");

    static {
        try {
            FileHandler fh = new FileHandler("wechat_viewer.log", true);
            fh.setFormatter(new SimpleFormatter());
            LOG.addHandler(fh);
            LOG.setLevel(Level.ALL);
            LOG.info("=== WeChat Viewer 日志启动 ===");
        } catch (Exception e) {
            System.err.println("日志初始化失败: " + e.getMessage());
        }
    }

    private Stage primaryStage;
    private final ListView<MessageNode> chatListView = new ListView<>();
    private final ObservableList<MessageNode> chatMessages = FXCollections.observableArrayList();
    private final ObservableList<Contact> allFriends = FXCollections.observableArrayList();
    private final ObservableList<Contact> allGroups = FXCollections.observableArrayList();
    private javafx.collections.transformation.FilteredList<Contact> filteredData;
    private final Label statusLabel = new Label("就绪");

    private String decryptPath = "";
    private String currentTalker = "";
    private String currentTalkerName = "";
    private int currentOffset = 0;
    private Integer cachedXorKey = null;

    private final ExecutorService executorService = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "WechatIO");
        t.setDaemon(true);
        return t;
    });

    public static void main(String[] args) {
        launch(args);
    }

    @Override
    public void start(Stage primaryStage) {
        this.primaryStage = primaryStage;
        primaryStage.setTitle("WeChat Viewer");
        setupUI();

        String defaultPath = getDefaultDecryptedPath();
        if (defaultPath != null && new File(defaultPath).exists()) {
            this.decryptPath = defaultPath;
            this.cachedXorKey = null;
            LOG.info("[启动] 自动加载 decrypted 路径: " + defaultPath);
            setStatus("自动加载路径: " + defaultPath);
            initData();
        }
    }

    private String getDefaultDecryptedPath() {
        File f = new File("decrypted");
        if (f.exists() && f.isDirectory()) return f.getAbsolutePath();
        try {
            java.net.URL url = WechatClone.class.getResource("/py/decrypted");
            if (url != null && "file".equals(url.getProtocol())) {
                File g = new File(url.toURI());
                if (g.exists()) return g.getAbsolutePath();
            }
        } catch (Exception ignored) {}
        return null;
    }

    private void setupUI() {
        filteredData = new javafx.collections.transformation.FilteredList<>(allFriends, p -> true);
        ListView<Contact> contactListView = new ListView<>(filteredData);
        contactListView.setPrefWidth(280);
        contactListView.setStyle("-fx-background-color: #F8F9FA;");
        contactListView.setCellFactory(param -> new ContactCell());
        contactListView.setContextMenu(buildContactContextMenu(contactListView));

        chatListView.setItems(chatMessages);
        chatListView.setCellFactory(param -> new MessageCell());
        chatListView.setStyle("-fx-background-color: #F5F5F7;");

        Button btnOpen = styledButton("📂 导入数据", "#0A84FF");
        Button btnExport = styledButton("📤 导出记录", "#30D158");
        Button btnFriends = styledButton("👤 好友", "#666666");
        Button btnGroups = styledButton("🏠 群聊", "#666666");

        TextField searchField = new TextField();
        searchField.setPromptText("🔍 搜索联系人…");
        searchField.setStyle("-fx-background-color: #FFFFFF; -fx-text-fill: #1C1C1E; -fx-prompt-text-fill: #999999; -fx-background-radius: 8; -fx-padding: 8 12; -fx-font-size: 14px; -fx-border-color: #DDDDDD;");
        HBox.setHgrow(searchField, Priority.ALWAYS);

        HBox topBar = new HBox(12, btnOpen, btnExport, btnFriends, btnGroups, searchField);
        topBar.setPadding(new Insets(10, 16, 10, 16));
        topBar.setAlignment(Pos.CENTER_LEFT);
        topBar.setStyle("-fx-background-color: #FFFFFF; -fx-border-color: #E5E5E5; -fx-border-width: 0 0 1 0;");

        Label chatTitle = new Label("请选择左侧联系人");
        chatTitle.setStyle("-fx-text-fill: #1C1C1E; -fx-font-size: 17px; -fx-font-weight: bold;");
        HBox chatHeader = new HBox(chatTitle);
        chatHeader.setPadding(new Insets(16, 20, 16, 20));
        chatHeader.setAlignment(Pos.CENTER_LEFT);
        chatHeader.setStyle("-fx-background-color: #FFFFFF; -fx-border-color: #E5E5E5; -fx-border-width: 0 0 1 0;");

        Button btnLoadMore = new Button("⬆ 加载更多历史记录");
        btnLoadMore.setMaxWidth(Double.MAX_VALUE);
        btnLoadMore.setStyle("-fx-background-color: #F0F0F0; -fx-text-fill: #007AFF; -fx-font-size: 13px; -fx-padding: 10 0;");
        btnLoadMore.setOnAction(e -> loadMoreHistory());

        VBox chatBox = new VBox(chatHeader, btnLoadMore, chatListView);
        VBox.setVgrow(chatListView, Priority.ALWAYS);
        chatBox.setStyle("-fx-background-color: #F5F5F7;");

        statusLabel.setStyle("-fx-text-fill: #666666; -fx-font-size: 12px; -fx-padding: 6 20;");
        HBox statusBar = new HBox(statusLabel);
        statusBar.setStyle("-fx-background-color: #F5F5F7; -fx-border-color: #E5E5E5; -fx-border-width: 1 0 0 0;");

        Label sideTitle = new Label("微信");
        sideTitle.setStyle("-fx-text-fill: #1C1C1E; -fx-font-size: 22px; -fx-font-weight: bold; -fx-padding: 16 0 10 20;");
        VBox leftPanel = new VBox(sideTitle, contactListView);
        VBox.setVgrow(contactListView, Priority.ALWAYS);
        leftPanel.setStyle("-fx-background-color: #F8F9FA;");
        leftPanel.setPrefWidth(280);

        btnOpen.setOnAction(e -> handleOpenFolder());
        btnExport.setOnAction(e -> handleExport());           // 已修复
        btnFriends.setOnAction(e -> updateSource(allFriends, contactListView));
        btnGroups.setOnAction(e -> updateSource(allGroups, contactListView));

        searchField.textProperty().addListener((o, old, v) ->
                filteredData.setPredicate(c -> v == null || v.isEmpty() ||
                        c.displayName.toLowerCase().contains(v.toLowerCase()) ||
                        c.username.toLowerCase().contains(v.toLowerCase())));

        contactListView.getSelectionModel().selectedItemProperty().addListener((o, old, sel) -> {
            if (sel != null) {
                currentTalker = sel.username;
                currentTalkerName = sel.displayName;
                currentOffset = 0;
                chatTitle.setText(sel.displayName);
                loadMessagesAsync(currentTalker, 50, 0, false);
            }
        });

        BorderPane root = new BorderPane();
        root.setTop(topBar);
        root.setLeft(leftPanel);
        root.setCenter(chatBox);
        root.setBottom(statusBar);
        root.setStyle("-fx-background-color: #F5F5F7;");

        Scene scene = new Scene(root, 1360, 860);
        scene.setFill(Color.rgb(245, 245, 247));
        injectCSS(scene);

        primaryStage.setScene(scene);
        primaryStage.show();
    }

    private void injectCSS(Scene scene) {
        String css = ".list-view { -fx-background-color: transparent; } " +
                ".list-cell { -fx-background-color: transparent; -fx-text-fill: #1C1C1E; -fx-padding: 6 10; } " +
                ".list-cell:selected { -fx-background-color: #E5E5E5; } " +
                ".scroll-bar:vertical .thumb { -fx-background-color: #C7C7CC; -fx-background-radius: 4; }";
        try {
            File tmp = File.createTempFile("wcv", ".css");
            tmp.deleteOnExit();
            Files.write(tmp.toPath(), css.getBytes(StandardCharsets.UTF_8));
            scene.getStylesheets().add(tmp.toURI().toURL().toExternalForm());
        } catch (Exception ignored) {}
    }

    private Button styledButton(String text, String bg) {
        Button btn = new Button(text);
        btn.setStyle("-fx-background-color: " + bg + "; -fx-text-fill: white; -fx-background-radius: 8; -fx-padding: 8 16; -fx-font-size: 14px;");
        btn.setOnMouseEntered(e -> btn.setOpacity(0.9));
        btn.setOnMouseExited(e -> btn.setOpacity(1.0));
        return btn;
    }

    private ContextMenu buildContactContextMenu(ListView<Contact> listView) {
        MenuItem detail = new MenuItem("👤 查看详细资料");
        detail.setOnAction(e -> {
            Contact c = listView.getSelectionModel().getSelectedItem();
            if (c != null) showContactDetail(c);
        });
        MenuItem export = new MenuItem("📤 导出该聊天记录");
        export.setOnAction(e -> {
            Contact c = listView.getSelectionModel().getSelectedItem();
            if (c != null) exportChat(c.username, c.displayName);
        });
        return new ContextMenu(detail, new SeparatorMenuItem(), export);
    }

    private void showContactDetail(Contact c) {
        Platform.runLater(() -> {
            Alert alert = new Alert(Alert.AlertType.INFORMATION);
            alert.setTitle("联系人资料");
            alert.setHeaderText(c.displayName);
            alert.setContentText("用户名: " + c.username);
            alert.showAndWait();
        });
    }

    private void updateSource(ObservableList<Contact> list, ListView<Contact> view) {
        filteredData = new javafx.collections.transformation.FilteredList<>(list, p -> true);
        view.setItems(filteredData);
    }

    private void loadMessagesAsync(String talker, int limit, int offset, boolean appendMode) {
        if (!appendMode) chatMessages.clear();
        setStatus("正在加载消息...");
        Task<List<MessageNode>> task = new Task<List<MessageNode>>() {
            @Override
            protected List<MessageNode> call() {
                return fetchMessagesFromDB(talker, limit, offset);
            }
        };
        task.setOnSucceeded(e -> {
            List<MessageNode> msgs = task.getValue();
            if (appendMode) chatMessages.addAll(0, msgs);
            else chatMessages.addAll(msgs);
            if (!chatMessages.isEmpty()) chatListView.scrollTo(chatMessages.size() - 1);
            setStatus("共 " + chatMessages.size() + " 条消息");
        });
        executorService.submit(task);
    }

    private void loadMoreHistory() {
        if (currentTalker.isEmpty()) return;
        currentOffset += 50;
        loadMessagesAsync(currentTalker, 50, currentOffset, true);
    }

    private List<MessageNode> fetchMessagesFromDB(String talker, int limit, int offset) {
        List<MessageNode> results = new ArrayList<>();
        String talkerMd5 = cn.hutool.crypto.SecureUtil.md5(talker).toLowerCase();
        String tableName = "Msg_" + talkerMd5;

        for (int i = 0; i < 20; i++) {
            String dbPath = decryptPath + "/message/message_" + i + ".db";
            if (!new File(dbPath).exists()) continue;
            try (Connection conn = DriverManager.getConnection("jdbc:sqlite:" + dbPath)) {
                if (!tableExists(conn, tableName)) continue;
                PreparedStatement ps = conn.prepareStatement(
                        "SELECT local_type, status, create_time, message_content, WCDB_CT_message_content " +
                                "FROM " + tableName + " ORDER BY create_time DESC LIMIT ? OFFSET ?");
                ps.setInt(1, limit);
                ps.setInt(2, offset);
                ResultSet rs = ps.executeQuery();
                while (rs.next()) {
                    boolean isMine = rs.getInt("status") == 2;
                    MessageNode n = buildNode(rs.getLong("local_type"), rs.getInt("WCDB_CT_message_content"),
                            isMine, rs.getLong("create_time"), talker, rs);
                    if (n != null) results.add(n);
                }
                if (!results.isEmpty()) break;
            } catch (Exception e) {
                LOG.log(Level.WARNING, "[fetchMessages] db=" + dbPath, e);
            }
        }
        results.sort(Comparator.comparingLong(m -> m.time));
        return results;
    }

    private List<MessageNode> fetchAllMessagesFromDB(String talker) {
        List<MessageNode> results = new ArrayList<>();
        String talkerMd5 = cn.hutool.crypto.SecureUtil.md5(talker).toLowerCase();
        String tableName = "Msg_" + talkerMd5;

        for (int i = 0; i < 20; i++) {
            String dbPath = decryptPath + "/message/message_" + i + ".db";
            if (!new File(dbPath).exists()) continue;
            try (Connection conn = DriverManager.getConnection("jdbc:sqlite:" + dbPath)) {
                if (!tableExists(conn, tableName)) continue;
                ResultSet rs = conn.prepareStatement(
                        "SELECT local_type, status, create_time, message_content, WCDB_CT_message_content " +
                                "FROM " + tableName + " ORDER BY create_time ASC").executeQuery();
                while (rs.next()) {
                    boolean isMine = rs.getInt("status") == 2;
                    MessageNode n = buildNode(rs.getLong("local_type"), rs.getInt("WCDB_CT_message_content"),
                            isMine, rs.getLong("create_time"), talker, rs);
                    if (n != null) results.add(n);
                }
                if (!results.isEmpty()) break;
            } catch (Exception e) {
                LOG.log(Level.WARNING, "[fetchAll] db=" + dbPath, e);
            }
        }
        return results;
    }

    private boolean tableExists(Connection conn, String tableName) throws Exception {
        ResultSet rs = conn.createStatement().executeQuery(
                "SELECT name FROM sqlite_master WHERE type='table' AND name='" + tableName + "'");
        return rs.next();
    }

    private MessageNode buildNode(long localType, int wcdbCt, boolean isMine, long time, String talker, ResultSet rs) throws Exception {
        if (localType == LOCAL_TYPE_SYSTEM) {
            if (wcdbCt == WCDB_CT_TEXT) {
                String c = rs.getString("message_content");
                if (c != null && !c.trim().isEmpty())
                    return new MessageNode(time, "系统", c, MessageNode.TYPE_TEXT);
            }
            return null;
        }

        if (localType == LOCAL_TYPE_IMAGE) {
            String md5 = null;
            byte[] blob = rs.getBytes("message_content");
            if (blob != null) {
                md5 = extractValue(new String(blob, StandardCharsets.UTF_8), "md5");
                if (md5 == null) md5 = extractMd5FromBytes(blob);
            }
            if (md5 == null || md5.isEmpty())
                return new MessageNode(time, isMine ? "我" : talker, "[图片，MD5获取失败]", MessageNode.TYPE_TEXT);
            return new MessageNode(time, isMine ? "我" : talker, md5, MessageNode.TYPE_IMAGE);
        }

        if (localType == LOCAL_TYPE_TEXT) {
            if (wcdbCt != WCDB_CT_TEXT) return null;
            String raw = rs.getString("message_content");
            if (raw == null || raw.trim().isEmpty()) return null;
            String sender, content;
            int idx = raw.indexOf(":\n");
            if (idx > 0 && idx < 60 && raw.substring(0, idx).matches("[\\w@.\\-]+")) {
                sender = raw.substring(0, idx);
                content = raw.substring(idx + 2);
            } else {
                sender = isMine ? "我" : talker;
                content = raw;
            }
            if (content.trim().isEmpty()) return null;
            return new MessageNode(time, sender, content, MessageNode.TYPE_TEXT);
        }
        return null;
    }

    private void loadDecryptedImageAsync(String imgMd5, ImageView target, Label placeholder) {
        LOG.info("[IMAGE-START] 开始异步加载图片 | md5=" + imgMd5 + " | decryptPath=" + decryptPath);
        Thread t = new Thread(() -> {
            Image img = loadDecryptedImage(imgMd5);
            Platform.runLater(() -> {
                if (img != null && !img.isError()) {
                    LOG.info("[IMAGE-SUCCESS] 图片加载并解密成功 | md5=" + imgMd5);
                    target.setImage(img);
                    if (placeholder != null) placeholder.setVisible(false);
                } else {
                    LOG.severe("[IMAGE-FAIL] 图片最终加载失败 | md5=" + imgMd5);
                    if (placeholder != null) {
                        String shortMd5 = imgMd5.length() > 8 ? imgMd5.substring(0, 8) + "…" : imgMd5;
                        placeholder.setText("🖼 图片加载失败 (MD5: " + shortMd5 + ")");
                        placeholder.setStyle("-fx-text-fill: #FF3B30; -fx-font-size: 13px;");
                    }
                }
            });
        }, "ImgLoader-" + imgMd5.substring(0, Math.min(8, imgMd5.length())));
        t.setDaemon(true);
        t.start();
    }

    private Image loadDecryptedImage(String imgMd5) {
        if (imgMd5 == null || imgMd5.length() < 2) {
            LOG.warning("[IMAGE] MD5为空或过短");
            return null;
        }
        String subDir = imgMd5.substring(0, 2);
        LOG.info("[IMAGE] 开始查找 | md5=" + imgMd5 + " | subDir=" + subDir + " | decryptPath=" + decryptPath);

        List<File> candidates = new ArrayList<>();
        candidates.add(new File(decryptPath + "/FileStorage/MsgImg/" + subDir + "/" + imgMd5 + ".dat"));
        candidates.add(new File(decryptPath + "/FileStorage/Image/" + subDir + "/" + imgMd5 + ".dat"));
        candidates.add(new File(decryptPath + "/FileStorage/MsgImg/" + imgMd5 + ".dat"));
        candidates.add(new File(decryptPath + "/FileStorage/Image/" + imgMd5 + ".dat"));
        scanMonthDirs(new File(decryptPath + "/FileStorage/Image"), subDir, imgMd5, candidates);
        scanMonthDirs(new File(decryptPath + "/FileStorage/MsgImg"), subDir, imgMd5, candidates);

        for (File f : candidates) {
            LOG.info("[IMAGE-CANDIDATE] 检查路径: " + f.getAbsolutePath() + " | exists=" + f.exists() + " | size=" + (f.exists() ? f.length() : 0));
            if (!f.exists()) continue;

            try {
                byte[] data = Files.readAllBytes(f.toPath());
                if (data.length < 4) {
                    LOG.warning("[IMAGE] 文件过小: " + f.getAbsolutePath());
                    continue;
                }

                if (cachedXorKey != null) {
                    LOG.info("[IMAGE] 尝试缓存 key=" + cachedXorKey);
                    Image img = tryDecrypt(data, cachedXorKey);
                    if (img != null) return img;
                }

                int detected = detectKey(data);
                LOG.info("[IMAGE] 特征头检测 key=" + detected);
                Image img = tryDecrypt(data, detected);
                if (img != null) {
                    cachedXorKey = detected;
                    LOG.info("[IMAGE] 特征头检测成功，key=" + detected);
                    return img;
                }

                LOG.info("[IMAGE] 特征头失败，开始暴力破解 0-255...");
                for (int k = 0; k < 256; k++) {
                    img = tryDecrypt(data, k);
                    if (img != null) {
                        cachedXorKey = k;
                        LOG.info("[IMAGE] 暴力破解成功！key=" + k);
                        return img;
                    }
                }
                LOG.warning("[IMAGE] 256种 key 全部失败: " + f.getAbsolutePath());
            } catch (Exception e) {
                LOG.log(Level.SEVERE, "[IMAGE] 读取/解密异常: " + f.getAbsolutePath(), e);
            }
        }
        LOG.severe("[IMAGE] 未找到任何有效 .dat 文件 | md5=" + imgMd5);
        return null;
    }

    private void scanMonthDirs(File root, String subDir, String md5, List<File> out) {
        if (!root.isDirectory()) return;
        File[] dirs = root.listFiles(f -> f.isDirectory() && f.getName().matches("\\d{4}-\\d{2}"));
        if (dirs == null) return;
        for (File d : dirs) {
            out.add(new File(d, subDir + "/" + md5 + ".dat"));
        }
    }

    private Image tryDecrypt(byte[] data, int key) {
        byte[] decoded = new byte[data.length];
        for (int i = 0; i < data.length; i++) decoded[i] = (byte) (data[i] ^ key);
        try {
            Image img = new Image(new ByteArrayInputStream(decoded), 0, 0, true, true);
            if (img.isError()) {
                LOG.warning("[IMAGE] tryDecrypt - Image.isError()=true");
                return null;
            }
            return img;
        } catch (Exception e) {
            LOG.log(Level.FINE, "[IMAGE] tryDecrypt 异常", e);
            return null;
        }
    }

    private int detectKey(byte[] data) {
        if (data.length < 4) return 0;
        int[][] headers = {
                {0xFF, 0xD8, 0xFF},
                {0x89, 0x50, 0x4E, 0x47},
                {0x47, 0x49, 0x46, 0x38},
                {0x42, 0x4D},
                {0x52, 0x49, 0x46, 0x46}
        };
        for (int[] h : headers) {
            int key = (data[0] & 0xFF) ^ h[0];
            boolean match = true;
            for (int i = 1; i < h.length && i < data.length; i++) {
                if (((data[i] & 0xFF) ^ h[i]) != key) {
                    match = false;
                    break;
                }
            }
            if (match) return key;
        }
        return 0;
    }

    // ==================== 已修复的导出方法 ====================
    private void handleExport() {
        if (currentTalker.isEmpty()) {
            showAlert("提示", "请先选择联系人或群聊");
            return;
        }
        exportChat(currentTalker, currentTalkerName);
    }

    private void exportChat(String talker, String talkerName) {
        FileChooser fc = new FileChooser();
        fc.setTitle("导出聊天记录");
        fc.setInitialFileName("微信聊天_" + talkerName + "_" + new SimpleDateFormat("yyyyMMdd").format(new Date()) + ".csv");
        fc.getExtensionFilters().add(new FileChooser.ExtensionFilter("CSV 文件", "*.csv"));
        File save = fc.showSaveDialog(primaryStage);
        if (save == null) return;

        setStatus("正在导出全部聊天记录…");
        Task<Integer> task = new Task<Integer>() {
            @Override
            protected Integer call() throws Exception {
                List<MessageNode> all = fetchAllMessagesFromDB(talker);
                writeCsv(all, save);
                return all.size();
            }
        };
        task.setOnSucceeded(e -> {
            setStatus("导出完成，共 " + task.getValue() + " 条");
            showAlert("导出成功", "共导出 " + task.getValue() + " 条记录\n文件: " + save.getAbsolutePath());
        });
        task.setOnFailed(e -> {
            LOG.log(Level.SEVERE, "导出失败", task.getException());
            setStatus("导出失败");
        });
        executorService.submit(task);
    }

    private void writeCsv(List<MessageNode> msgs, File file) throws Exception {
        SimpleDateFormat sdf = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss");
        try (BufferedWriter bw = new BufferedWriter(new OutputStreamWriter(new FileOutputStream(file), StandardCharsets.UTF_8))) {
            bw.write("\uFEFF"); // BOM
            bw.write("时间,发送方,消息类型,内容");
            bw.newLine();
            for (MessageNode m : msgs) {
                String time = sdf.format(new Date(m.time * 1000L));
                String type = m.msgType == MessageNode.TYPE_IMAGE ? "图片" : "文字";
                String content = m.msgType == MessageNode.TYPE_IMAGE ? "[图片 MD5:" + m.content + "]" : m.content.replace("\n", " ");
                bw.write(csv(time) + "," + csv(m.sender) + "," + csv(type) + "," + csv(content));
                bw.newLine();
            }
        }
        LOG.info("[export] 写入完成: " + file.getAbsolutePath() + " (" + msgs.size() + "条)");
    }

    private String csv(String s) {
        if (s == null) return "";
        s = s.replace("\"", "\"\"");
        if (s.contains(",") || s.contains("\n") || s.contains("\"")) s = "\"" + s + "\"";
        return s;
    }

    private void handleOpenFolder() {
        DirectoryChooser chooser = new DirectoryChooser();
        File f = chooser.showDialog(primaryStage);
        if (f != null) {
            decryptPath = f.getAbsolutePath();
            cachedXorKey = null;
            setStatus("已加载: " + decryptPath);
            initData();
        }
    }

    private void initData() {
        if (decryptPath == null || decryptPath.isEmpty()) return;
        allFriends.clear();
        allGroups.clear();
        String dbPath = decryptPath + "/contact/contact.db";
        LOG.info("[initData] 联系人库: " + dbPath);

        try (Connection conn = DriverManager.getConnection("jdbc:sqlite:" + dbPath)) {
            ResultSet rs;
            try {
                rs = conn.createStatement().executeQuery(
                        "SELECT username, nick_name, remark FROM contact " +
                                "WHERE (type & 3) = 3 AND username NOT LIKE 'gh_%'");
            } catch (Exception ex) {
                LOG.warning("[initData] type列不存在，使用降级查询");
                rs = conn.createStatement().executeQuery(
                        "SELECT username, nick_name, remark FROM contact WHERE username NOT LIKE 'gh_%'");
            }

            int fc = 0, gc = 0;
            while (rs.next()) {
                String u = rs.getString("username");
                String n = rs.getString("remark");
                if (n == null || n.isEmpty()) n = rs.getString("nick_name");
                Contact c = new Contact(u, n == null ? "未知" : n);
                if (u.endsWith("@chatroom")) {
                    allGroups.add(c);
                    gc++;
                } else {
                    allFriends.add(c);
                    fc++;
                }
            }
            LOG.info("[initData] 好友=" + fc + " 群=" + gc);
            setStatus("已加载 " + fc + " 位好友，" + gc + " 个群聊");
        } catch (Exception e) {
            LOG.log(Level.SEVERE, "[initData] 加载失败", e);
            setStatus("联系人加载失败");
        }
    }

    private void showFullScreenImage(Image img) {
        Stage dlg = new Stage();
        dlg.setTitle("图片查看（ESC / 点击关闭）");
        dlg.initOwner(primaryStage);

        ImageView fv = new ImageView(img);
        fv.setPreserveRatio(true);
        double sw = javafx.stage.Screen.getPrimary().getBounds().getWidth() * 0.85;
        double sh = javafx.stage.Screen.getPrimary().getBounds().getHeight() * 0.85;
        fv.setFitWidth(Math.min(img.getWidth(), sw));
        fv.setFitHeight(Math.min(img.getHeight(), sh));

        ScrollPane sp = new ScrollPane(fv);
        sp.setFitToWidth(true);
        sp.setFitToHeight(true);
        sp.setStyle("-fx-background: #F5F5F7;");

        Scene sc = new Scene(sp, Math.min(img.getWidth() + 40, sw), Math.min(img.getHeight() + 40, sh));
        sc.setFill(Color.rgb(245, 245, 247));
        sc.setOnKeyPressed(e -> { if (e.getCode() == javafx.scene.input.KeyCode.ESCAPE) dlg.close(); });
        fv.setOnMouseClicked(e -> dlg.close());
        dlg.setScene(sc);
        dlg.show();
    }

    private String extractValue(String xml, String attr) {
        if (xml == null || attr == null) return null;
        Matcher m = Pattern.compile(attr + "\\s*=\\s*\"([^\"]+)\"").matcher(xml);
        if (m.find()) return m.group(1);
        m = Pattern.compile("<" + attr + "\\s*>([^<]+)</" + attr + "\\s*>").matcher(xml);
        if (m.find()) return m.group(1);
        return null;
    }

    private String extractMd5FromBytes(byte[] blob) {
        Matcher m = Pattern.compile("[0-9a-fA-F]{32}").matcher(new String(blob, StandardCharsets.ISO_8859_1));
        return m.find() ? m.group().toLowerCase() : null;
    }

    private String formatTime(long ts) {
        return new SimpleDateFormat("yyyy-MM-dd HH:mm").format(new Date(ts * 1000L));
    }

    private void setStatus(String msg) {
        Platform.runLater(() -> statusLabel.setText(msg));
        LOG.info("[status] " + msg);
    }

    private void showAlert(String title, String msg) {
        Platform.runLater(() -> {
            Alert a = new Alert(Alert.AlertType.INFORMATION);
            a.setTitle(title);
            a.setHeaderText(null);
            a.setContentText(msg);
            a.show();
        });
    }

    // Cell 类（白色主题适配）
    public class ContactCell extends ListCell<Contact> {
        private final HBox row = new HBox(10);
        private final Label avatar = new Label();
        private final Label name = new Label();

        public ContactCell() {
            avatar.setStyle("-fx-background-color: #0A84FF; -fx-text-fill: white; -fx-font-size: 14px; -fx-font-weight: bold; -fx-min-width: 36; -fx-min-height: 36; -fx-background-radius: 8; -fx-alignment: center;");
            name.setStyle("-fx-text-fill: #1C1C1E; -fx-font-size: 14px;");
            row.setAlignment(Pos.CENTER_LEFT);
            row.setPadding(new Insets(8));
            row.getChildren().addAll(avatar, name);
        }

        @Override
        protected void updateItem(Contact item, boolean empty) {
            super.updateItem(item, empty);
            if (empty || item == null) {
                setGraphic(null);
                return;
            }
            avatar.setText(item.displayName.isEmpty() ? "?" : item.displayName.substring(0, 1));
            name.setText(item.displayName);
            setGraphic(row);
        }
    }

    public class MessageCell extends ListCell<MessageNode> {
        private final VBox container = new VBox(4);
        private final Label header = new Label();
        private final Text txt = new Text();
        private final ImageView imgView = new ImageView();
        private final Label imgPlaceholder = new Label("🖼 图片加载中…");
        private final VBox bubble = new VBox(6);

        public MessageCell() {
            header.setStyle("-fx-font-size: 11px; -fx-text-fill: #666666;");
            txt.setWrappingWidth(620);
            txt.setStyle("-fx-fill: #1C1C1E; -fx-font-size: 15px;");
            imgView.setFitWidth(280);
            imgView.setPreserveRatio(true);
            imgView.setStyle("-fx-cursor: hand;");
            imgView.setOnMouseClicked(e -> {
                if (imgView.getImage() != null) showFullScreenImage(imgView.getImage());
            });
            imgPlaceholder.setStyle("-fx-text-fill: #666666; -fx-font-size: 13px;");

            bubble.setEffect(new DropShadow(6, Color.rgb(0, 0, 0, 0.15)));
            container.setPadding(new Insets(6, 18, 6, 18));

            MenuItem copy = new MenuItem("📋 复制文字");
            copy.setOnAction(e -> {
                ClipboardContent cc = new ClipboardContent();
                cc.putString(txt.getText());
                Clipboard.getSystemClipboard().setContent(cc);
            });
            setContextMenu(new ContextMenu(copy));
        }

        @Override
        protected void updateItem(MessageNode item, boolean empty) {
            super.updateItem(item, empty);
            if (empty || item == null) {
                setGraphic(null);
                return;
            }

            boolean isMine = "我".equals(item.sender);
            boolean isSys = "系统".equals(item.sender);

            header.setText(formatTime(item.time) + "   " + item.sender);
            bubble.getChildren().clear();
            container.getChildren().clear();

            if (isSys) {
                Label sl = new Label(item.content);
                sl.setStyle("-fx-text-fill: #666666; -fx-font-size: 12px; -fx-background-color: #F0F0F0; -fx-background-radius: 8; -fx-padding: 4 12;");
                HBox hb = new HBox(sl);
                hb.setAlignment(Pos.CENTER);
                container.setAlignment(Pos.CENTER);
                container.getChildren().add(hb);
                setGraphic(container);
                return;
            }

            if (item.msgType == MessageNode.TYPE_IMAGE) {
                imgView.setImage(null);
                imgPlaceholder.setText("🖼 图片加载中…");
                imgPlaceholder.setVisible(true);
                bubble.getChildren().addAll(imgPlaceholder, imgView);
                loadDecryptedImageAsync(item.content, imgView, imgPlaceholder);
            } else {
                txt.setText(item.content);
                bubble.getChildren().add(txt);
            }

            if (isMine) {
//                bubble.setStyle("-fx-background-color: #95EC69; -fx-background-radius: 18 18 4 18; -fx-padding: 10 16;");
                bubble.setStyle("-fx-background-color: #00C375; -fx-background-radius: 18 18 4 18; -fx-padding: 10 16;");
                VBox wrapper = new VBox(4, header, bubble);
                wrapper.setAlignment(Pos.CENTER_RIGHT);
                container.setAlignment(Pos.CENTER_RIGHT);
                container.getChildren().add(wrapper);
            } else {
                bubble.setStyle("-fx-background-color: #FFFFFF; -fx-background-radius: 18 18 18 4; -fx-padding: 10 16; -fx-border-color: #E5E5E5; -fx-border-width: 1;");
                VBox wrapper = new VBox(4, header, bubble);
                wrapper.setAlignment(Pos.CENTER_LEFT);
                container.setAlignment(Pos.CENTER_LEFT);
                container.getChildren().add(wrapper);
            }
            setGraphic(container);
        }
    }

    public static class MessageNode {
        public static final int TYPE_TEXT = 0;
        public static final int TYPE_IMAGE = 1;
        long time;
        String sender;
        String content;
        int msgType;

        public MessageNode(long t, String s, String c, int mt) {
            time = t;
            sender = s;
            content = c;
            msgType = mt;
        }
    }

    public static class Contact {
        String username;
        String displayName;

        public Contact(String u, String d) {
            username = u;
            displayName = d;
        }

        @Override
        public String toString() {
            return displayName;
        }
    }
}