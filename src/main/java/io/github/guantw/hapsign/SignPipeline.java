package io.github.guantw.hapsign;

import com.google.gson.JsonObject;
import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

final class SignPipeline {
    record Options(Path hap, String bundle, String country, String deviceType, String serial, String deviceUdid,
                   Path state, Path work, Path outputDirectory, Path output, boolean overwrite, boolean keep,
                   boolean install, boolean capability, boolean refreshToken, boolean refreshSigning,
                   String browser, int callbackPort, int authTimeout) {}

    final Options options;
    final AppPaths paths;
    final Diagnostics log;
    final Cancellation cancellation;
    final BiConsumer<Integer, String> progress;
    final Consumer<JsonObject> events;
    private final String password;
    private Installer installer;
    private Authentication authentication;
    private HuaweiApi api;
    private String udid, team = "", certificateId = "", certificateObject = "", deviceId = "", csr = "";
    private JsonObject app;
    private Path p12, cer, p7b, temporaryDirectory;
    Path signedHap;
    boolean capability;

    SignPipeline(AppPaths paths, Options options, Diagnostics log, Cancellation cancellation,
                 BiConsumer<Integer, String> progress, Consumer<JsonObject> events) throws IOException {
        this.paths = paths; this.options = options; this.log = log; this.cancellation = cancellation;
        this.progress = progress; this.events = events; password = paths.env("HAPSIGN_KEYSTORE_PASSWORD", "123456");
        udid = options.deviceUdid().strip(); capability = options.capability();
        if (!udid.isEmpty() && !Diagnostics.validUdid(udid)) throw new IllegalArgumentException("设备 UDID 必须是 64 位十六进制字符串");
        if (options.output() != null) {
            Path output = options.output().toAbsolutePath().normalize();
            if (output.equals(options.hap().toAbsolutePath().normalize()) || Files.exists(output) && Files.isSameFile(output, options.hap()))
                throw new IllegalArgumentException("签名输出不能覆盖输入 HAP，请指定其他路径");
            if (!output.getFileName().toString().toLowerCase(java.util.Locale.ROOT).endsWith(".hap"))
                throw new IllegalArgumentException("签名输出路径必须以 .hap 结尾");
            if (Files.exists(output) && !options.overwrite()) throw new IllegalArgumentException("签名输出已存在；如需覆盖请显式启用覆盖");
        }
    }

    void run() throws Exception {
        cancellation.check();
        update(2, "正在准备");
        try {
            if (options.install()) step(7, "检测设备连接", () -> udid = installer().udid());
            if (Hap.signed(options.hap())) {
                signedHap = options.hap();
                if (options.output() != null) publishExisting();
            } else {
                if (!options.install() && !options.serial().isEmpty()) step(7, "检测设备连接", () -> udid = installer().udid());
                if (paths.platform.equals("windows")) Files.createDirectories(options.work());
                else Files.createDirectories(options.work(), java.nio.file.attribute.PosixFilePermissions.asFileAttribute(java.nio.file.attribute.PosixFilePermissions.fromString("rwx------")));
                if (options.refreshToken()) Files.deleteIfExists(options.state().resolve(".token_cache.json"));
                JsonObject cached = options.refreshToken() || options.refreshSigning() ? null : cachedMetadata();
                if (cached != null) {
                    p12 = Path.of(Json.string(cached, "p12_path")); cer = Path.of(Json.string(cached, "cer_path")); p7b = Path.of(Json.string(cached, "p7b_path"));
                    log.info("复用有效签名材料");
                } else {
                    if (udid.isEmpty()) step(7, "检测设备连接", () -> udid = installer().udid());
                    authentication = new Authentication(paths, options.state(), cancellation, log, events);
                    login(false);
                    if (capability) step(38, "查询应用信息", () -> {
                        team = api.team(); app = api.app(team, options.bundle());
                        if (app == null || !Json.string(app, "pureFlag").equals("1")) {
                            capability = false; log.warning("未找到对应 HarmonyOS 应用，回退到普通 Test Profile");
                        }
                    });
                    step(40, "生成密钥对和 CSR", this::generateKeys);
                    step(52, "申请证书", this::certificate);
                    step(64, "注册调试设备", () -> deviceId = api.registerDevice(team, udid, options.deviceType()));
                    step(75, "创建调试 Profile", this::provision);
                }
                step(86, "签名 HAP", this::sign);
            }
            if (options.install()) step(95, "安装 HAP 到设备", () -> installer().install(signedHap));
            update(100, options.install() ? "安装完成" : "签名完成");
        } finally {
            if (installer != null) installer.close();
            if (authentication != null) authentication.close();
            if (temporaryDirectory != null) {
                try (var files = Files.walk(temporaryDirectory)) {
                    for (Path path : files.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(path);
                }
            }
        }
    }

    private Installer installer() {
        if (installer == null) installer = new Installer(paths, options.serial(), cancellation, log);
        return installer;
    }

    private void update(int percent, String label) {
        if (progress != null) progress.accept(percent, label);
    }

    @FunctionalInterface private interface Step { void run() throws Exception; }

    private void step(int percent, String label, Step operation) throws Exception {
        cancellation.check(); update(percent, label); log.info(label);
        try { operation.run(); }
        catch (Http.TokenExpired e) {
            log.warning("登录已失效，等待重新授权"); login(true); operation.run();
        }
        cancellation.check();
    }

    private void login(boolean refresh) throws Exception {
        update(18, "等待华为账号授权");
        api = authentication.authenticate(refresh, options.browser(), options.country(), options.callbackPort(), options.authTimeout());
        update(30, "账号认证完成");
    }

    JsonObject cachedMetadata() {
        Path metadata = options.work().resolve("metadata.json");
        if (!Files.isRegularFile(metadata)) return null;
        try {
            JsonObject value = Json.read(metadata);
            if (!options.bundle().equals(Json.string(value, "bundle_name"))) return null;
            if (!value.has("enable_capability") || !value.get("enable_capability").isJsonPrimitive() || !value.getAsJsonPrimitive("enable_capability").isBoolean()) return null;
            boolean effective = value.get("enable_capability").getAsBoolean();
            var requested = value.has("requested_enable_capability") ? value.get("requested_enable_capability") : value.get("enable_capability");
            if (!requested.isJsonPrimitive() || !requested.getAsJsonPrimitive().isBoolean()) return null;
            boolean requestedMode = requested.getAsBoolean();
            if (effective && !requestedMode || requestedMode != options.capability()) return null;
            String cachedUdid = Json.string(value, "udid").strip();
            if (!Diagnostics.validUdid(cachedUdid) || !udid.isEmpty() && !udid.equalsIgnoreCase(cachedUdid)) return null;
            for (String name : List.of("p12_path", "cer_path", "p7b_path"))
                if (Json.string(value, name).isEmpty() || !Files.isRegularFile(Path.of(Json.string(value, name)))) return null;
            if (!SigningValidity.reusable(Path.of(Json.string(value, "cer_path")), Path.of(Json.string(value, "p7b_path")))) return null;
            udid = cachedUdid; capability = effective; return value;
        } catch (IOException | RuntimeException e) { return null; }
    }

    private void generateKeys() throws Exception {
        var toolchain = paths.toolchain();
        String stem = "auto_debug_" + options.bundle();
        p12 = options.work().resolve(stem + ".p12"); Path request = options.work().resolve(stem + ".csr");
        Files.deleteIfExists(p12);
        Processes.run(List.of(toolchain.keytool().toString(), "-genkeypair", "-alias", Config.KEY_ALIAS, "-keyalg", Config.KEY_ALG,
                "-keysize", Config.KEY_SIZE, "-validity", Integer.toString(Config.KEY_VALIDITY_DAYS), "-keystore", p12.toString(),
                "-storepass", password, "-dname", Config.KEY_DNAME), Duration.ofSeconds(60), cancellation).requireSuccess("生成密钥");
        Processes.run(List.of(toolchain.keytool().toString(), "-certreq", "-alias", Config.KEY_ALIAS, "-keystore", p12.toString(),
                "-storepass", password, "-file", request.toString(), "-sigalg", Config.SIGN_ALG), Duration.ofSeconds(60), cancellation).requireSuccess("生成 CSR");
        csr = Files.readString(request);
    }

    private void certificate() throws Exception {
        if (team.isEmpty()) team = api.team();
        try { api.request("POST", Config.API_AGREEMENT, "", Json.object(), true); }
        catch (Cancellation.Cancelled e) { throw e; }
        catch (Exception e) { log.debug("协议确认未返回成功，继续申请证书"); }
        String name = "auto_debug_" + team + ".cer";
        try {
            JsonObject old = api.findCertificate(team, name);
            if (old != null && !Json.string(old, "id").isEmpty())
                api.request("DELETE", Config.API_CERT_DELETE, team, Json.object("certIds", List.of(Json.string(old, "id"))), false);
        } catch (Cancellation.Cancelled e) { throw e; }
        catch (Exception e) { log.debug("旧证书清理未完成，继续申请"); }
        JsonObject payload = Json.object("csr", csr, "certName", name, "certType", "1");
        if (capability) payload.addProperty("reqSource", "IDE");
        HuaweiApi.successful(api.request("POST", Config.API_CERT_ADD, team, payload, true), "申请证书");
        JsonObject created = api.findCertificate(team, name);
        if (created == null) throw new IOException("申请后未找到调试证书");
        certificateId = Json.string(created, "id"); certificateObject = Json.string(created, "certObjectId");
        cer = options.work().resolve("auto_debug_" + options.bundle() + ".cer");
        api.download(certificateObject, team, cer);
    }

    private void provision() throws Exception {
        JsonObject payload = Json.object("certList", List.of(certificateId), "packageName", options.bundle(),
                "deviceList", List.of(deviceId), "provisionName", capability ? "auto_" + options.bundle() : options.bundle(),
                "aclPermissionList", Hap.aclPermissions(options.hap()));
        if (capability) {
            payload.addProperty("appId", Json.string(app, "appId")); payload.addProperty("provisionType", "1"); payload.addProperty("reqSource", "IDE");
        }
        JsonObject response = api.request("POST", capability ? Config.API_REAL_PROVISION_ADD : Config.API_TEST_PROVISION_ADD, team, payload, false);
        HuaweiApi.successful(response, "创建 Profile");
        JsonObject target = capability && response.has("provisionInfo") && response.get("provisionInfo").isJsonObject() ? response.getAsJsonObject("provisionInfo") : response;
        String url = Json.string(target, "provisionFileUrl"), id = Json.string(target, "id");
        if (url.isEmpty()) throw new IOException("Profile 响应缺少下载地址");
        p7b = options.work().resolve("auto_debug_" + options.bundle() + ".p7b");
        api.download(url, team, p7b);
        if (!id.isEmpty()) {
            try { api.request("DELETE", Config.API_PROVISION_DELETE + "?" + Http.form(java.util.Map.of("id", id)), team, Json.object(), false); }
            catch (Cancellation.Cancelled e) { throw e; }
            catch (Exception e) { log.warning("远端 Profile 清理失败: " + e.getMessage()); }
        }
        Json.write(options.work().resolve("metadata.json"), Json.object("creation_date", LocalDate.now().toString(), "bundle_name", options.bundle(),
                "p12_path", p12.toString(), "cer_path", cer.toString(), "p7b_path", p7b.toString(), "team_id", team,
                "cert_object_id", certificateObject, "udid", udid, "key_alias", Config.KEY_ALIAS,
                "requested_enable_capability", options.capability(), "enable_capability", capability));
    }

    private void sign() throws Exception {
        String name = options.hap().getFileName().toString(); name = name.substring(0, name.length() - 4) + "_signed.hap";
        boolean persistent = options.keep() || options.output() != null;
        if (!persistent) temporaryDirectory = Files.createTempDirectory("hapsign-signed-");
        Path destination = options.output() != null ? options.output() : (persistent ? options.outputDirectory() : temporaryDirectory).resolve(name);
        Files.createDirectories(destination.getParent());
        Path staged = destination.resolveSibling(".hapsign-" + UUID.randomUUID() + ".signing.tmp.hap");
        try {
            var tools = paths.toolchain();
            Processes.run(List.of(tools.java().toString(), "-jar", tools.signer().toString(), "sign-app", "-mode", "localSign",
                    "-keyAlias", Config.KEY_ALIAS, "-keyPwd", password, "-appCertFile", cer.toString(), "-profileFile", p7b.toString(),
                    "-inFile", options.hap().toString(), "-signAlg", Config.HAP_SIGN_ALG, "-keystoreFile", p12.toString(),
                    "-keystorePwd", password, "-outFile", staged.toString(), "-compatibleVersion", Config.HAP_COMPATIBLE_VERSION, "-signCode", "1"),
                    Duration.ofMinutes(5), cancellation).requireSuccess("HAP 签名");
            cancellation.check();
            publish(staged, destination, options.output() == null || options.overwrite());
            signedHap = destination;
            if (persistent && options.output() == null) maintainOutputs(destination);
        } finally { Files.deleteIfExists(staged); }
    }

    private void publishExisting() throws IOException {
        Files.createDirectories(options.output().getParent());
        Path staged = Files.createTempFile(options.output().getParent(), ".hapsign-", ".copying.tmp.hap");
        try {
            Files.copy(options.hap(), staged, StandardCopyOption.REPLACE_EXISTING);
            cancellation.check(); publish(staged, options.output(), options.overwrite()); signedHap = options.output();
        } finally { Files.deleteIfExists(staged); }
    }

    static void publish(Path staged, Path destination, boolean overwrite) throws IOException {
        if (overwrite) { Files.move(staged, destination, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING); return; }
        try { Files.createLink(destination, staged); }
        catch (FileAlreadyExistsException e) { throw e; }
        catch (IOException | UnsupportedOperationException e) {
            // FAT/exFAT have no hard links. CREATE_NEW still preserves explicit no-overwrite.
            var output = Files.newOutputStream(destination, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
            try (output) { Files.copy(staged, output); }
            catch (IOException copyFailure) { Files.deleteIfExists(destination); throw copyFailure; }
        }
        Files.deleteIfExists(staged);
    }

    private void maintainOutputs(Path destination) {
        Path manifest = options.outputDirectory().resolve(".hapsign-signed-haps.json");
        try {
            if (Files.isRegularFile(manifest)) {
                JsonObject previous = Json.read(manifest);
                for (var item : Json.array(previous, "generated_haps")) {
                    if (!item.isJsonPrimitive() || !item.getAsJsonPrimitive().isString()) continue;
                    String name = item.getAsString(); Path candidate = options.outputDirectory().resolve(name);
                    if (name.contains("/") || name.contains("\\") || !name.toLowerCase(java.util.Locale.ROOT).endsWith(".hap")) continue;
                    if (Files.isRegularFile(candidate) && !Files.isSameFile(candidate, destination) && !Files.isSameFile(candidate, options.hap())) Files.delete(candidate);
                }
            }
            Json.write(manifest, Json.object("version", 1, "generated_haps", List.of(destination.getFileName().toString())));
        } catch (IOException | RuntimeException e) { log.warning("签名已完成，但产物清单更新失败: " + e.getMessage()); }
    }
}
