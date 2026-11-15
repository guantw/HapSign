package io.github.guantw.hapsign;

import com.formdev.flatlaf.FlatLightLaf;
import java.awt.Color;
import java.util.Arrays;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;

public final class Main {
    public static void main(String[] args) {
        AppPaths paths = new AppPaths();
        boolean gui = args.length == 0 || Arrays.asList(args).contains("--gui") || Arrays.asList(args).contains("--smoke-test");
        if (gui) {
            System.setProperty("apple.awt.application.name", "HapSign");
            FlatLightLaf.setup();
            UIManager.put("Component.arc", 12); UIManager.put("Button.arc", 12); UIManager.put("TextComponent.arc", 12);
            UIManager.put("Component.focusColor", new Color(0x7563DB));
            UIManager.put("Component.accentColor", new Color(0x6955D5));
            UIManager.put("defaultFont", UIManager.getFont("defaultFont").deriveFont(14f));
            SwingUtilities.invokeLater(() -> {
                try {
                    MainWindow window = new MainWindow(paths);
                    window.addWindowListener(new java.awt.event.WindowAdapter() {
                        @Override public void windowClosed(java.awt.event.WindowEvent event) { System.exit(0); }
                    });
                    window.setVisible(true);
                    if (Arrays.asList(args).contains("--smoke-test")) {
                        var timer = new javax.swing.Timer(700, event -> {
                            String screenshot = System.getProperty("hapsign.screenshot", "");
                            if (!screenshot.isEmpty()) window.savePreview(java.nio.file.Path.of(screenshot));
                            window.dispose();
                        });
                        timer.setRepeats(false); timer.start();
                    }
                } catch (Exception e) {
                    System.err.println("无法启动 HapSign: " + Diagnostics.redact(e.getMessage())); System.exit(1);
                }
            });
            return;
        }
        Cancellation cancellation = new Cancellation();
        CountDownLatch finished = new CountDownLatch(1);
        Thread shutdown = new Thread(() -> {
            cancellation.cancel();
            try { finished.await(10, TimeUnit.SECONDS); }
            catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        }, "hapsign-cancellation");
        Runtime.getRuntime().addShutdownHook(shutdown);
        int result;
        try { result = new Cli(paths, cancellation).run(args); }
        finally { finished.countDown(); }
        Runtime.getRuntime().removeShutdownHook(shutdown);
        System.exit(result);
    }
}
