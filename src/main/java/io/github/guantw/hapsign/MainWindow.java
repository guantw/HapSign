package io.github.guantw.hapsign;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Desktop;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.awt.RenderingHints;
import java.awt.datatransfer.DataFlavor;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import javax.imageio.ImageIO;
import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JFileChooser;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JProgressBar;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import javax.swing.SwingWorker;
import javax.swing.TransferHandler;
import javax.swing.filechooser.FileNameExtensionFilter;

final class MainWindow extends JFrame {
    static final Color BACKGROUND = new Color(0xF5F6FA), INK = new Color(0x20293B), MUTED = new Color(0x768095), ACCENT = new Color(0x6955D5);
    private final AppPaths paths;
    private final Diagnostics log;
    private Settings settings;
    private Path logPath, selected, definitions;
    private String bundle;
    private Cancellation cancellation;
    private SwingWorker<String, Void> worker;
    private boolean closeAfterCancel;
    private final JLabel fileName = label("将 HAP 文件拖放到这里", 19, true, INK);
    private final JLabel fileDetail = label("支持 .hap 文件，也可以点击下方按钮选择", 13, false, MUTED);
    private final JLabel badge = label("等待选择", 12, true, MUTED);
    private final JLabel status = label("选择一个 HAP 文件即可开始", 13, false, MUTED);
    private final JButton choose = new JButton("选择 HAP"), check = new JButton("检测设备"), start = new JButton("签名并安装");
    private final JButton clear = new JButton("移除"), cancel = new JButton("取消"), preferences = new JButton("设置");
    private final JButton permissions = new JButton("查看权限"), resign = new JButton("重新签名…");
    private final JProgressBar progress = new JProgressBar(0, 100);
    private final JTextArea logs = new JTextArea();

    MainWindow(AppPaths paths) throws IOException {
        super("HapSign"); this.paths = paths; settings = Settings.load(paths); log = new Diagnostics(paths, false);
        logPath = log.configureFile(paths, settings);
        setDefaultCloseOperation(DO_NOTHING_ON_CLOSE);
        setMinimumSize(new Dimension(730, 660)); setSize(850, 760); setLocationRelativeTo(null);
        BufferedImage icon = ImageIO.read(MainWindow.class.getResource("/icons/hapsign.png"));
        setIconImage(icon);
        if (java.awt.Taskbar.isTaskbarSupported() && java.awt.Taskbar.getTaskbar().isSupported(java.awt.Taskbar.Feature.ICON_IMAGE))
            java.awt.Taskbar.getTaskbar().setIconImage(icon);
        JPanel root = new JPanel(new BorderLayout(0, 24)); root.setBackground(BACKGROUND);
        root.setBorder(BorderFactory.createEmptyBorder(30, 34, 24, 34)); setContentPane(root);
        JPanel header = new JPanel(new BorderLayout(16, 0)); header.setOpaque(false);
        JLabel logo = new JLabel(new javax.swing.ImageIcon(icon.getScaledInstance(52, 52, java.awt.Image.SCALE_SMOOTH)));
        header.add(logo, BorderLayout.WEST);
        JPanel heading = new JPanel(); heading.setOpaque(false); heading.setLayout(new BoxLayout(heading, BoxLayout.Y_AXIS));
        heading.add(label("HapSign", 27, true, INK)); heading.add(Box.createVerticalStrut(3)); heading.add(label("轻松签名，安装到你的 HarmonyOS 设备", 13, false, MUTED));
        header.add(heading, BorderLayout.CENTER);
        JPanel topActions = new JPanel(new FlowLayout(FlowLayout.RIGHT, 10, 10)); topActions.setOpaque(false);
        topActions.add(label("v" + Config.VERSION, 12, false, MUTED)); topActions.add(preferences); header.add(topActions, BorderLayout.EAST);
        preferences.setPreferredSize(new Dimension(74, 34)); choose.setPreferredSize(new Dimension(112, 36));
        choose.setMaximumSize(choose.getPreferredSize());
        root.add(header, BorderLayout.NORTH);

        JPanel body = new JPanel(new BorderLayout(0, 22)); body.setOpaque(false); root.add(body, BorderLayout.CENTER);
        JPanel fileCard = new Card(new BorderLayout(0, 22)); fileCard.setBorder(BorderFactory.createEmptyBorder(24, 26, 24, 26));
        JPanel cardHeading = new JPanel(new BorderLayout()); cardHeading.setOpaque(false);
        cardHeading.add(label("应用文件", 14, true, INK), BorderLayout.WEST);
        JPanel badgeRow = new JPanel(new FlowLayout(FlowLayout.RIGHT, 12, 0)); badgeRow.setOpaque(false);
        badgeRow.add(badge); badgeRow.add(permissions); badgeRow.add(clear); permissions.setVisible(false);
        cardHeading.add(badgeRow, BorderLayout.EAST); clear.setVisible(false); fileCard.add(cardHeading, BorderLayout.NORTH);
        JPanel drop = new JPanel(); drop.setOpaque(false); drop.setLayout(new BoxLayout(drop, BoxLayout.Y_AXIS));
        JLabel fileIcon = label("HAP", 16, true, ACCENT); fileIcon.setAlignmentX(Component.CENTER_ALIGNMENT);
        fileIcon.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createLineBorder(new Color(0xE8E3F9), 1, true), BorderFactory.createEmptyBorder(18, 20, 18, 20)));
        drop.add(Box.createVerticalStrut(8)); drop.add(fileIcon); drop.add(Box.createVerticalStrut(20));
        fileName.setAlignmentX(Component.CENTER_ALIGNMENT); fileDetail.setAlignmentX(Component.CENTER_ALIGNMENT);
        drop.add(fileName); drop.add(Box.createVerticalStrut(8)); drop.add(fileDetail); drop.add(Box.createVerticalStrut(20));
        choose.setAlignmentX(Component.CENTER_ALIGNMENT); drop.add(choose); drop.add(Box.createVerticalStrut(6)); fileCard.add(drop, BorderLayout.CENTER);
        fileCard.setTransferHandler(new TransferHandler() {
            @Override public boolean canImport(TransferSupport support) { return worker == null && support.isDataFlavorSupported(DataFlavor.javaFileListFlavor); }
            @Override public boolean importData(TransferSupport support) {
                if (!canImport(support)) return false;
                try {
                    @SuppressWarnings("unchecked") List<File> files = (List<File>) support.getTransferable().getTransferData(DataFlavor.javaFileListFlavor);
                    if (files.size() != 1) { showError("请一次选择一个 HAP 文件"); return false; }
                    load(files.getFirst().toPath()); return selected != null;
                } catch (Exception e) { showError(e.getMessage()); return false; }
            }
        });
        body.add(fileCard, BorderLayout.NORTH);

        JPanel activity = new Card(new BorderLayout(0, 14)); activity.setBorder(BorderFactory.createEmptyBorder(20, 24, 20, 24));
        JPanel activityHeading = new JPanel(new BorderLayout()); activityHeading.setOpaque(false);
        activityHeading.add(label("运行记录", 14, true, INK), BorderLayout.WEST); activityHeading.add(status, BorderLayout.EAST);
        activity.add(activityHeading, BorderLayout.NORTH);
        logs.setEditable(false); logs.setBackground(Color.WHITE); logs.setLineWrap(true); logs.setWrapStyleWord(true); logs.setForeground(MUTED); logs.setFont(logs.getFont().deriveFont(13f));
        logs.setBorder(BorderFactory.createEmptyBorder(8, 0, 8, 0)); logs.setText("准备好后，连接设备并允许 USB 调试。\n首次签名会打开华为账号授权页面。");
        JScrollPane scroll = new JScrollPane(logs); scroll.setBorder(BorderFactory.createEmptyBorder()); activity.add(scroll, BorderLayout.CENTER);
        progress.setVisible(false); progress.setPreferredSize(new Dimension(100, 5)); progress.setForeground(ACCENT); activity.add(progress, BorderLayout.SOUTH);
        body.add(activity, BorderLayout.CENTER);

        JPanel footer = new JPanel(new BorderLayout()); footer.setOpaque(false);
        footer.add(label("签名材料与输出文件保存在本机", 12, false, MUTED), BorderLayout.WEST);
        JPanel actions = new JPanel(new FlowLayout(FlowLayout.RIGHT, 10, 0)); actions.setOpaque(false);
        start.putClientProperty("JButton.buttonType", "roundRect"); start.setBackground(ACCENT); start.setForeground(Color.WHITE);
        start.setPreferredSize(new Dimension(148, 40)); check.setPreferredSize(new Dimension(104, 40)); cancel.setVisible(false); start.setEnabled(false);
        resign.setVisible(false); resign.setPreferredSize(new Dimension(118, 40));
        actions.add(cancel); actions.add(check); actions.add(resign); actions.add(start); footer.add(actions, BorderLayout.EAST); root.add(footer, BorderLayout.SOUTH);

        choose.addActionListener(event -> chooseFile()); clear.addActionListener(event -> clearFile()); preferences.addActionListener(event -> settings());
        check.addActionListener(event -> runTask(() -> {
            try (Installer installer = new Installer(paths, "", cancellation, log)) {
                String udid = installer.udid();
                if (selected != null && Hap.signed(selected)) {
                    var profile = HapPermissions.read(selected, definitions).embedded();
                    if (profile != null && profile.type().equals("debug")) {
                        if (profile.covers(udid)) return "原签名包含此设备";
                        log.warning("原签名的调试 Profile 未包含此设备，请选择“重新签名”");
                        return "原签名未包含此设备";
                    }
                }
                return "设备已连接，可以开始";
            }
        }));
        permissions.addActionListener(event -> showPermissions());
        resign.addActionListener(event -> {
            int choice = JOptionPane.showOptionDialog(this, "为已连接设备重签，保留原文件。连接多台时可选择目标。\n仅重签时如未连接设备，将尝试复用缓存设备。\n输出目录  " + paths.output(),
                    "重新签名", JOptionPane.DEFAULT_OPTION, JOptionPane.QUESTION_MESSAGE, null,
                    new Object[]{"仅重签", "重签并安装", "取消"}, "仅重签");
            if (choice == 0 || choice == 1) start(true, choice == 1);
        });
        start.addActionListener(event -> start(false, true)); cancel.addActionListener(event -> cancelTask());
        log.listeners.add(message -> SwingUtilities.invokeLater(() -> {
            logs.append(message + "\n"); logs.setCaretPosition(logs.getDocument().getLength());
        }));
        addWindowListener(new WindowAdapter() {
            @Override public void windowClosing(WindowEvent event) {
                if (worker == null) dispose();
                else if (!closeAfterCancel && JOptionPane.showConfirmDialog(MainWindow.this, "任务仍在执行。中断并完成清理后退出？", "退出 HapSign", JOptionPane.YES_NO_OPTION) == JOptionPane.YES_OPTION) {
                    closeAfterCancel = true; cancelTask();
                }
            }
            @Override public void windowClosed(WindowEvent event) { log.close(); }
        });
    }

    private void chooseFile() {
        JFileChooser picker = new JFileChooser(); picker.setFileFilter(new FileNameExtensionFilter("HarmonyOS 应用 (*.hap)", "hap"));
        if (picker.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) load(picker.getSelectedFile().toPath());
    }

    void load(Path raw) {
        if (worker != null) return;
        try {
            Path path = Hap.resolve(paths, raw.toString()); String detected = Hap.bundle(path); boolean signed = Hap.signed(path);
            bundle = detected; selectFile(path, Files.size(path));
            badge.setText(signed ? "已签名" : "待签名"); badge.setForeground(signed ? new Color(0x258361) : ACCENT);
            start.setText(signed ? "安装到设备" : "签名并安装"); start.setEnabled(true); clear.setVisible(true);
            status.setText("已就绪"); status.setForeground(MUTED); progress.setVisible(false);
            resign.setVisible(signed); permissions.setVisible(true); permissions.setText("查看权限");
            definitions = null;
            displayPermissions(paths.permissionDefinitions());
        } catch (Exception e) { showError(e.getMessage()); }
    }

    private void selectFile(Path path, long bytes) {
        selected = path;
        fileName.setText(path.getFileName().toString()); fileName.setToolTipText(path.toString());
        fileDetail.setText(bundle + "  ·  " + String.format(java.util.Locale.ROOT, "%.1f MiB", bytes / 1048576.0));
    }

    private void displayPermissions(Path source) throws IOException {
        var parsed = HapPermissions.read(selected, source);
        definitions = source;
        var report = parsed.inspect(false, paths.state(settings).resolve(bundle));
        permissions.setText("查看权限 · " + parsed.requested().size());
        logs.setText(HapPermissions.describe(report));
        logs.setCaretPosition(0);
        if (!Json.array(report, "unknown_permissions").isEmpty()) status.setText("有未识别权限，请查看权限");
        else if (parsed.embedded() != null && !Json.array(report, "missing_acls").isEmpty()) status.setText("原签名缺少权限，建议重签");
        else if (!Json.array(report, "ungrantable_permissions").isEmpty()) status.setText("存在无法通过 ACL 申请的权限");
        else status.setText("权限已分析");
    }

    private void showPermissions() {
        try {
            var report = HapPermissions.read(selected, definitions).inspect(false, paths.state(settings).resolve(bundle));
            JTextArea text = new JTextArea(HapPermissions.describe(report), 18, 46);
            text.setLineWrap(true); text.setEditable(false); text.setCaretPosition(0);
            if (JOptionPane.showOptionDialog(this, new JScrollPane(text), "应用权限与签名 Profile",
                    JOptionPane.DEFAULT_OPTION, JOptionPane.PLAIN_MESSAGE, null, new Object[]{"选择 SDK 权限定义…", "关闭"}, "关闭") != 0) return;
            JFileChooser picker = new JFileChooser();
            picker.setDialogTitle("选择 SDK 中的 PermissionDefinitions.json");
            picker.setFileFilter(new FileNameExtensionFilter("权限定义 (*.json)", "json"));
            if (picker.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) displayPermissions(picker.getSelectedFile().toPath());
        } catch (Exception e) { showError(e.getMessage()); }
    }

    private void clearFile() {
        selected = null; bundle = null; fileName.setText("将 HAP 文件拖放到这里"); fileName.setToolTipText(null);
        fileDetail.setText("支持 .hap 文件，也可以点击下方按钮选择"); badge.setText("等待选择"); badge.setForeground(MUTED);
        clear.setVisible(false); start.setEnabled(false); start.setText("签名并安装"); status.setText("选择一个 HAP 文件即可开始");
        resign.setVisible(false); permissions.setVisible(false); logs.setText("");
    }

    private void start(boolean reSign, boolean install) {
        if (selected == null || worker != null) return;
        Path input = selected; String selectedBundle = bundle; Settings selectedSettings = settings;
        runTask(() -> {
            var tools = paths.toolchain();
            List<String> missing = tools.missing(reSign || !Hap.signed(input), install);
            if (!missing.isEmpty()) throw new IOException("工具链不完整：\n" + String.join("\n", missing));
            Path state = paths.state(selectedSettings);
            String serial = "";
            if (reSign && tools.missing(false, true).isEmpty()) {
                try (Installer installer = new Installer(paths, "", cancellation, log)) {
                    String[] targets = installer.targets(true).stream().map(device -> Json.string(device, "serial")).toArray(String[]::new);
                    if (targets.length == 1) serial = targets[0];
                    else if (targets.length > 1) {
                        var selection = new java.util.concurrent.FutureTask<>(() -> JOptionPane.showInputDialog(this, "选择目标设备", "重新签名",
                                JOptionPane.QUESTION_MESSAGE, null, targets, targets[0]));
                        SwingUtilities.invokeAndWait(selection);
                        if (selection.get() == null) throw new Cancellation.Cancelled();
                        serial = selection.get().toString();
                    } else if (!install) log.info("无已连接设备，尝试复用缓存中的设备");
                }
            }
            SignPipeline.Options options = new SignPipeline.Options(input, selectedBundle, "CN", "4", serial, "", state, state.resolve(selectedBundle), paths.output(),
                    null, false, !install || selectedSettings.keepSignedHap(), install, reSign, false, false, false, definitions, selectedSettings.browserMode(), 0, 600,
                    decision -> CertificateDialog.ask(this, decision));
            SignPipeline pipeline = new SignPipeline(paths, options, log, cancellation,
                    (percent, message) -> SwingUtilities.invokeLater(() -> { progress.setValue(percent); status.setText(message); }),
                    event -> SwingUtilities.invokeLater(() -> {
                        JTextArea address = new JTextArea(Json.string(event, "verification_uri"), 4, 48); address.setLineWrap(true); address.setWrapStyleWord(true); address.setEditable(false);
                        JOptionPane.showMessageDialog(this, new Object[]{"请在浏览器中打开以下一次性地址：", new JScrollPane(address)}, "账号授权", JOptionPane.INFORMATION_MESSAGE);
                    }));
            pipeline.run();
            if (reSign && options.keep()) {
                log.info("重签文件：" + pipeline.signedHap);
                if (!install) {
                    long size = Files.size(pipeline.signedHap);
                    SwingUtilities.invokeLater(() -> selectFile(pipeline.signedHap, size));
                }
            }
            return install ? "安装完成" : "重签完成";
        });
    }

    private void runTask(Callable<String> action) {
        if (worker != null) return;
        cancellation = new Cancellation(); logs.setText(""); status.setText("正在准备…"); status.setForeground(MUTED);
        progress.setValue(0); progress.setVisible(true); choose.setEnabled(false); check.setEnabled(false); start.setEnabled(false); clear.setEnabled(false); preferences.setEnabled(false);
        cancel.setVisible(true); cancel.setEnabled(true);
        permissions.setEnabled(false); resign.setEnabled(false);
        worker = new SwingWorker<>() {
            @Override protected String doInBackground() throws Exception { return action.call(); }
            @Override protected void done() {
                try { status.setText(get()); status.setForeground(new Color(0x258361)); progress.setValue(100); }
                catch (InterruptedException e) { Thread.currentThread().interrupt(); }
                catch (ExecutionException e) {
                    Throwable cause = e.getCause();
                    if (cause instanceof Cancellation.Cancelled) { status.setText("已取消"); progress.setValue(0); }
                    else {
                        status.setText("未能完成");
                        status.setForeground(new Color(0xB54646));
                        String message = cause.getMessage();
                        if (cause instanceof AgentChecks.Stop stop && stop.error.has("management_url"))
                            message += "\n" + Certificates.GUIDE;
                        log.error(message);
                        if (!closeAfterCancel) showError(message);
                    }
                } finally {
                    worker = null; choose.setEnabled(true); check.setEnabled(true); clear.setEnabled(true); preferences.setEnabled(true); start.setEnabled(selected != null); cancel.setVisible(false);
                    permissions.setEnabled(true); resign.setEnabled(true);
                    if (closeAfterCancel) dispose();
                }
            }
        };
        worker.execute();
    }

    private void cancelTask() { if (cancellation != null) { cancellation.cancel(); cancel.setEnabled(false); status.setText("正在取消并清理…"); } }

    private void settings() {
        JDialog dialog = new JDialog(this, "HapSign 设置", true);
        JPanel panel = new JPanel(new BorderLayout(0, 22)); panel.setBorder(BorderFactory.createEmptyBorder(24, 28, 24, 28));
        panel.add(label("偏好设置", 22, true, INK), BorderLayout.NORTH);
        JPanel form = new JPanel(new GridBagLayout());
        JComboBox<String> browser = new JComboBox<>(new String[]{"受控 Edge / Chrome", "内置 Chromium 优先", "系统默认浏览器"});
        browser.setSelectedIndex(List.of("playwright", "bundled").contains(settings.browserMode()) ? 1 : settings.browserMode().equals("system") ? 2 : 0);
        JComboBox<String> storage = new JComboBox<>(new String[]{"程序目录", "用户数据目录", "自定义目录"});
        storage.setSelectedIndex(settings.signingStorage().equals("appdata") ? 1 : settings.signingStorage().equals("custom") ? 2 : 0);
        JTextField custom = new JTextField(settings.customSigningDir(), 27); JButton browse = new JButton("浏览");
        JPanel customRow = new JPanel(new BorderLayout(8, 0)); customRow.add(custom, BorderLayout.CENTER); customRow.add(browse, BorderLayout.EAST);
        Runnable updateCustom = () -> { custom.setEnabled(storage.getSelectedIndex() == 2); browse.setEnabled(storage.getSelectedIndex() == 2); };
        storage.addActionListener(event -> updateCustom.run()); updateCustom.run();
        browse.addActionListener(event -> { JFileChooser chooser = new JFileChooser(); chooser.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY); if (chooser.showOpenDialog(dialog) == JFileChooser.APPROVE_OPTION) custom.setText(chooser.getSelectedFile().toString()); });
        JComboBox<String> level = new JComboBox<>(new String[]{"DEBUG", "INFO", "WARNING", "ERROR"}); level.setSelectedItem(settings.logLevel());
        JCheckBox sensitive = new JCheckBox("DEBUG 日志记录敏感数据", settings.logSensitiveData());
        JCheckBox keep = new JCheckBox("保留最新一个签名后的 HAP", settings.keepSignedHap());
        int row = 0;
        for (Object[] field : new Object[][]{{"登录浏览器", browser}, {"签名材料位置", storage}, {"自定义目录", customRow}, {"日志级别", level}, {"诊断选项", sensitive}, {"签名产物", keep}}) {
            GridBagConstraints constraints = new GridBagConstraints(); constraints.gridx = 0; constraints.gridy = row; constraints.anchor = GridBagConstraints.WEST; constraints.insets = new Insets(0, 0, 16, 18);
            form.add(new JLabel((String) field[0]), constraints); constraints.gridx = 1; constraints.weightx = 1; constraints.fill = GridBagConstraints.HORIZONTAL; constraints.insets.right = 0;
            form.add((Component) field[1], constraints); row++;
        }
        JPanel directories = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        for (String name : List.of("签名目录", "日志目录", "签名 HAP")) {
            JButton open = new JButton(name); directories.add(open);
            open.addActionListener(event -> {
                Path directory = name.equals("签名目录") ? paths.state(settings) : name.equals("日志目录") ? logPath.getParent() : paths.output();
                try { Files.createDirectories(directory); Desktop.getDesktop().open(directory.toFile()); }
                catch (IOException e) { showError(e.getMessage()); }
            });
        }
        JPanel middle = new JPanel(new BorderLayout(0, 8)); middle.add(form, BorderLayout.CENTER); middle.add(directories, BorderLayout.SOUTH); panel.add(middle, BorderLayout.CENTER);
        JButton save = new JButton("保存"), dismiss = new JButton("取消"); save.setBackground(ACCENT); save.setForeground(Color.WHITE);
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 10, 0)); buttons.add(dismiss); buttons.add(save); panel.add(buttons, BorderLayout.SOUTH);
        dismiss.addActionListener(event -> dialog.dispose());
        save.addActionListener(event -> {
            if (storage.getSelectedIndex() == 2 && custom.getText().isBlank()) { showError("请选择自定义签名目录"); return; }
            Settings updated = new Settings((String) level.getSelectedItem(), List.of("program", "appdata", "custom").get(storage.getSelectedIndex()), custom.getText().strip(),
                    List.of("system_controlled", "bundled", "system").get(browser.getSelectedIndex()), sensitive.isSelected(), keep.isSelected());
            try { updated.save(paths); logPath = log.configureFile(paths, updated); settings = updated; dialog.dispose(); }
            catch (IOException e) { showError(e.getMessage()); }
        });
        dialog.setContentPane(panel); dialog.pack(); dialog.setMinimumSize(dialog.getSize()); dialog.setLocationRelativeTo(this); dialog.setVisible(true);
    }

    private void showError(String message) { JOptionPane.showMessageDialog(this, Diagnostics.redact(java.util.Objects.toString(message, "操作失败")), "HapSign", JOptionPane.ERROR_MESSAGE); }

    void savePreview(Path path) {
        BufferedImage preview = new BufferedImage(getContentPane().getWidth(), getContentPane().getHeight(), BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = preview.createGraphics(); getContentPane().printAll(graphics); graphics.dispose();
        try { ImageIO.write(preview, "png", path.toFile()); }
        catch (IOException e) { log.error("无法保存预览: " + e.getMessage()); }
    }

    static JLabel label(String text, int size, boolean bold, Color color) {
        JLabel label = new JLabel(text); label.setFont(label.getFont().deriveFont(bold ? Font.BOLD : Font.PLAIN, size)); label.setForeground(color); return label;
    }

    private static final class Card extends JPanel {
        Card(java.awt.LayoutManager layout) { super(layout); setOpaque(false); }
        @Override protected void paintComponent(Graphics graphics) {
            Graphics2D g = (Graphics2D) graphics.create(); g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setColor(Color.WHITE); g.fillRoundRect(0, 0, getWidth(), getHeight(), 20, 20); g.setColor(new Color(0xE8EBF2));
            g.drawRoundRect(0, 0, getWidth() - 1, getHeight() - 1, 20, 20); g.dispose(); super.paintComponent(graphics);
        }
    }
}
