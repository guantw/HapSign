package io.github.guantw.hapsign;

import com.google.gson.JsonObject;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

final class Installer implements AutoCloseable {
    private static final Pattern FATAL = Pattern.compile("(?im)^\\s*(?:\\[fail\\]|error:|connect server failed\\b)|install_failed_");
    private static final Pattern UDID = Pattern.compile("\\b[0-9a-fA-F]{64}\\b");
    private final Path hdc;
    private String serial;
    private final Cancellation cancellation;
    private final Diagnostics log;
    private final String platform;
    private boolean checked;
    private ProcessHandle owned;
    private Instant ownedStarted;

    Installer(AppPaths paths, String serial, Cancellation cancellation, Diagnostics log) {
        hdc = paths.toolchain().hdc(); this.serial = serial; this.cancellation = cancellation; this.log = log; platform = paths.platform;
    }

    private List<String> command(String... arguments) {
        List<String> command = new ArrayList<>(); command.add(hdc.toString());
        if (!serial.isEmpty()) { command.add("-t"); command.add(serial); }
        command.addAll(List.of(arguments)); return command;
    }

    private Long listener() throws Exception {
        if (platform.equals("windows")) {
            String output = Processes.run(List.of("netstat", "-ano", "-p", "TCP"), Duration.ofSeconds(10), new Cancellation()).output();
            var match = Pattern.compile("(?m)TCP\\s+127\\.0\\.0\\.1:8710\\s+0\\.0\\.0\\.0:0\\s+\\S+\\s+(\\d+)\\s*$").matcher(output);
            return match.find() ? Long.valueOf(match.group(1)) : null;
        }
        try {
            String output = Processes.run(List.of("lsof", "-nP", "-iTCP:8710", "-sTCP:LISTEN", "-t"), Duration.ofSeconds(5), new Cancellation()).output().strip();
            if (!output.isEmpty() && output.lines().findFirst().orElse("").matches("\\d+")) return Long.valueOf(output.lines().findFirst().orElseThrow());
        } catch (IOException e) { log.debug("lsof 不可用，将尝试 /proc 查询"); }
        if (!platform.equals("linux")) return null;
        Set<String> inodes = new HashSet<>();
        for (String name : List.of("tcp", "tcp6")) {
            Path table = Path.of("/proc/net", name);
            if (!Files.isReadable(table)) continue;
            for (String line : Files.readAllLines(table)) {
                String[] fields = line.strip().split("\\s+");
                if (fields.length >= 10 && fields[3].equals("0A") && fields[1].endsWith(":2206")) inodes.add("socket:[" + fields[9] + "]");
            }
        }
        if (inodes.isEmpty()) return null;
        try (var processes = Files.list(Path.of("/proc"))) {
            for (Path process : processes.filter(p -> p.getFileName().toString().matches("\\d+")).toList()) {
                if (!Files.isReadable(process.resolve("fd"))) continue;
                try (var descriptors = Files.list(process.resolve("fd"))) {
                    for (Path descriptor : descriptors.toList()) {
                        if (Files.isSymbolicLink(descriptor) && inodes.contains(Files.readSymbolicLink(descriptor).toString()))
                            return Long.valueOf(process.getFileName().toString());
                    }
                } catch (IOException e) { /* Processes can exit while /proc is enumerated. */ }
            }
        }
        return null;
    }

    private void ensureServer() throws Exception {
        cancellation.check();
        if (checked) return;
        checked = true;
        Long before = listener();
        if (before != null) { log.info("使用既有 HDC 服务，本次任务不接管"); return; }
        Instant started = Instant.now();
        Processes.run(List.of(hdc.toString(), "start"), Duration.ofSeconds(10), new Cancellation()).requireSuccess("启动 HDC");
        Long pid = null;
        for (int i = 0; i < 8; i++) {
            pid = listener();
            if (pid != null) break;
            Thread.sleep(250);
        }
        if (pid == null) { log.warning("HDC 服务归属无法确认，本次任务不接管清理"); return; }
        ProcessHandle handle = ProcessHandle.of(pid).orElse(null);
        if (handle == null) return;
        Instant creation = handle.info().startInstant().orElse(null);
        if (creation != null && !creation.isBefore(started.minusSeconds(2))) { owned = handle; ownedStarted = creation; }
    }

    String udid() throws Exception {
        ensureServer();
        for (List<String> args : List.of(List.of("shell", "bm", "get", "--udid"), List.of("shell", "bm", "get", "-u"), List.of("shell", "param", "get", "const.product.udid"))) {
            Processes.Result result;
            try { result = Processes.run(command(args.toArray(String[]::new)), Duration.ofSeconds(15), cancellation); }
            catch (java.util.concurrent.TimeoutException e) { continue; }
            var match = UDID.matcher(result.output());
            if (result.code() == 0 && match.find()) return match.group();
        }
        throw new IOException("未检测到可用设备：请确认已连接并授权 USB 调试，或通过 --serial 指定目标");
    }

    List<JsonObject> targets(boolean connectedOnly) throws Exception {
        ensureServer();
        Processes.Result result = Processes.run(List.of(hdc.toString(), "list", "targets", "-v"), Duration.ofSeconds(15), cancellation);
        result.requireSuccess("hdc list targets");
        if (FATAL.matcher(result.output()).find()) throw new IOException("hdc list targets 失败: " + result.output().strip());
        return parseTargets(result.output(), connectedOnly);
    }

    String selectPhysical() throws Exception {
        serial = AgentChecks.physicalSerial(targets(true));
        return serial;
    }

    static List<JsonObject> parseTargets(String output, boolean connectedOnly) {
        List<JsonObject> targets = new ArrayList<>();
        for (String line : output.lines().toList()) {
            String[] fields = line.strip().split("\\s+", 4);
            if (fields[0].isEmpty() || fields[0].startsWith("[")) continue;
            String transport = fields.length > 1 ? fields[1] : "", status = fields.length > 2 ? fields[2] : "";
            boolean connected = status.equalsIgnoreCase("connected"), usb = transport.equalsIgnoreCase("USB");
            boolean localhost = fields[0].startsWith("127.0.0.1:") || fields[0].startsWith("localhost:");
            if (connectedOnly && !connected) continue;
            targets.add(Json.object("serial", fields[0], "transport", transport, "status", status, "host", fields.length > 3 ? fields[3] : "",
                    "connected", connected, "usb", usb, "localhost", localhost, "physical_candidate", usb && connected, "likely_emulator", localhost && !usb));
        }
        return targets;
    }

    void install(Path hap) throws Exception {
        ensureServer();
        Processes.Result result = Processes.run(command("install", "-r", hap.toString()), Duration.ofSeconds(60), cancellation);
        verifyInstall(result);
    }

    static void verifyInstall(Processes.Result result) throws IOException {
        result.requireSuccess("hdc install");
        if (FATAL.matcher(result.output()).find() || !result.output().toLowerCase(java.util.Locale.ROOT).contains("install bundle successfully"))
            throw new IOException("hdc install 未确认成功: " + result.output().strip());
    }

    JsonObject inspectBundle(String bundle) throws Exception {
        ensureServer();
        Processes.Result result = Processes.run(command("shell", "bm", "dump", "-n", bundle), Duration.ofSeconds(20), cancellation);
        var name = Pattern.compile("\"bundleName\"\\s*:\\s*\"([^\"]+)\"").matcher(result.output());
        if (result.code() != 0 || !name.find() || !name.group(1).equals(bundle)) throw new IOException("安装命令结束后 bm dump 未确认目标 bundle");
        var type = Pattern.compile("\"(?:appProvisionType|provisionType)\"\\s*:\\s*\"([^\"]+)\"").matcher(result.output());
        var version = Pattern.compile("\"versionName\"\\s*:\\s*\"([^\"]+)\"").matcher(result.output());
        return Json.object("bundle_name", bundle, "provision_type", type.find() ? type.group(1) : "", "version_name", version.find() ? version.group(1) : "");
    }

    @Override public void close() {
        if (owned == null) return;
        try {
            Long pid = listener();
            if (pid != null && pid == owned.pid() && ownedStarted.equals(owned.info().startInstant().orElse(null)))
                Processes.run(List.of(hdc.toString(), "kill"), Duration.ofSeconds(5), new Cancellation()).requireSuccess("清理本次 HDC 服务");
        } catch (Exception e) { log.warning("本次 HDC 服务清理失败: " + e.getMessage()); }
        finally { owned = null; }
    }
}
