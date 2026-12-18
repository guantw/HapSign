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
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

final class SignPipeline {
    record Options(Path hap, String bundle, String country, String deviceType, String serial, String deviceUdid,
                   Path state, Path work, Path outputDirectory, Path output, boolean overwrite, boolean keep,
                   boolean install, boolean resign, boolean capability, boolean refreshToken, boolean refreshSigning, Path definitions,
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
    String serial;
    JsonObject installedBundle;
    boolean capability;
    private HapPermissions permissions;
    private Set<String> requestedAcls;
    HapPermissions.Check checked;
    boolean resigned, profileRenewed;

    SignPipeline(AppPaths paths, Options options, Diagnostics log, Cancellation cancellation,
                 BiConsumer<Integer, String> progress, Consumer<JsonObject> events) throws IOException {
        this.paths = paths; this.options = options; this.log = log; this.cancellation = cancellation;
        this.progress = progress; this.events = events; password = paths.env("HAPSIGN_KEYSTORE_PASSWORD", "123456");
        serial = options.serial(); udid = options.deviceUdid().strip(); capability = options.capability();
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
        run(Hap.signed(options.hap()), false);
    }

    void run(boolean signed, boolean agent) throws Exception {
        cancellation.check();
        update(2, "正在准备");
        try {
            resigned = signed && options.resign();
            boolean passthrough = signed && !resigned;
            if (!passthrough || agent) {
                permissions = HapPermissions.read(options.hap(), options.definitions());
                if (agent) AgentChecks.requireDefinitions(permissions);
                if (!permissions.warning().isEmpty()) log.warning(permissions.warning());
            }
            if (agent && serial.equals("auto")) serial = installer().selectPhysical();
            if (options.install() || !serial.isEmpty() && (!passthrough || agent))
                step(7, "检测设备连接", () -> udid = installer().udid());
            if (passthrough) {
                if (agent) {
                    checked = AgentChecks.checkOriginal(permissions, options.bundle(), udid);
                    AgentChecks.verify(options.hap(), paths.toolchain(), cancellation);
                }
                signedHap = options.hap();
                if (options.output() != null) publishExisting();
            } else {
                boolean refresh = options.refreshToken() || options.refreshSigning();
                JsonObject cached = refresh ? null : cachedMetadata();
                boolean preserveIdentity = agent && !refresh;
                if (preserveIdentity && cached == null && (Files.exists(options.work().resolve("metadata.json"))
                        || Files.exists(options.work().resolve("auto_debug_" + options.bundle() + ".p12"))))
                    throw new AgentChecks.Stop("signing_refresh_required", "已有签名材料无法直接复用，替换前请核对设备、有效期及材料目录",
                            "优先找回可复用的材料。替换密钥或证书前需备份并取得授权。", false,
                            "work_dir", options.work().toString());
                HapPermissions.Profile previous = null;
                if (cached != null) {
                    p12 = Path.of(Json.string(cached, "p12_path")); cer = Path.of(Json.string(cached, "cer_path")); p7b = Path.of(Json.string(cached, "p7b_path"));
                    previous = HapPermissions.Profile.parse(Files.readAllBytes(p7b));
                    if (!previous.bundle().equals(options.bundle()) || !previous.type().equals("debug"))
                        throw new IOException("缓存的 Profile 与调试应用不匹配，请核对签名材料目录");
                }
                var plan = previous == null ? permissions.check(capability ? "system_basic" : "normal", Set.of()) : permissions.check(previous);
                if (!plan.unknown().isEmpty())
                    log.warning("以下权限尚未核实，请选择匹配的 SDK 权限定义（--definitions）：" + String.join("、", plan.unknown()));
                plan.requireGrantable();
                if (previous != null && previous.covers(udid) && plan.missing().isEmpty()) {
                    checked = plan;
                    log.info("复用签名材料，Profile 已覆盖目标设备和已识别的 ACL");
                } else {
                    if (previous != null) {
                        if (!plan.missing().isEmpty()) log.info("缓存 Profile 缺少 ACL：" + String.join("、", plan.missing()));
                        if (!previous.covers(udid)) log.info("缓存 Profile 不含目标设备");
                        team = Json.string(cached, "team_id");
                        certificateObject = Json.string(cached, "cert_object_id");
                        if (team.isBlank() || certificateObject.isBlank())
                            throw new IOException("缓存缺少团队或证书信息，无法单独更新 Profile。请核对签名材料目录");
                    }
                    if (agent && udid.isEmpty())
                        throw new AgentChecks.Stop("device_required", "无可复用的设备",
                                "使用已授权的 --serial、--serial auto 或可信的 --device-udid。", true);
                    if (udid.isEmpty()) step(7, "检测设备连接", () -> udid = installer().udid());
                    if (paths.platform.equals("windows")) Files.createDirectories(options.work());
                    else Files.createDirectories(options.work(), java.nio.file.attribute.PosixFilePermissions.asFileAttribute(java.nio.file.attribute.PosixFilePermissions.fromString("rwx------")));
                    authentication = new Authentication(paths, options.state(), cancellation, log, events);
                    login(options.refreshToken());
                    prepareProfile(cached, previous, plan, preserveIdentity);
                }
                step(86, resigned ? "重新签名 HAP" : "签名 HAP", () -> sign(agent));
            }
            if (options.install()) {
                boolean accepted = false;
                try {
                    step(95, "安装 HAP 到设备", () -> installer().install(signedHap));
                    accepted = true;
                    if (agent) installedBundle = installer().inspectBundle(options.bundle());
                } catch (IOException | java.util.concurrent.TimeoutException e) {
                    if (!agent) throw e;
                    var stop = new AgentChecks.Stop(accepted ? "install_unconfirmed" : "install_failed", e.getMessage(),
                            accepted ? "先在原设备确认包名，不要重复安装。" : "先排查安装错误。重试时仅用 install --agent 安装已验签的 signed_hap。",
                            false, "signed_hap", signedHap.toString(), "verified", true, "serial", serial);
                    if (!accepted) AgentChecks.addPermissionEvidence(stop.error, permissions, checked, requestedAcls, passthrough);
                    throw stop;
                }
            }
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
            if (!Diagnostics.validUdid(cachedUdid) || !resigned && !udid.isEmpty() && !udid.equalsIgnoreCase(cachedUdid)) return null;
            for (String name : List.of("p12_path", "cer_path", "p7b_path"))
                if (Json.string(value, name).isEmpty() || !Files.isRegularFile(Path.of(Json.string(value, name)))) return null;
            if (!SigningValidity.reusable(Path.of(Json.string(value, "cer_path")), Path.of(Json.string(value, "p7b_path")))) return null;
            if (udid.isEmpty()) udid = cachedUdid;
            capability = effective;
            return value;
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

    private void certificate(boolean preserveIdentity) throws Exception {
        if (team.isEmpty()) team = api.team();
        try { api.request("POST", Config.API_AGREEMENT, "", Json.object(), true); }
        catch (Cancellation.Cancelled e) { throw e; }
        catch (Exception e) { log.debug("协议确认未返回成功，继续申请证书"); }
        String name = "auto_debug_" + team + ".cer";
        if (!preserveIdentity) {
            try {
                JsonObject old = api.findCertificate(team, "certName", name);
                if (old != null && !Json.string(old, "id").isEmpty())
                    api.request("DELETE", Config.API_CERT_DELETE, team, Json.object("certIds", List.of(Json.string(old, "id"))), false);
            } catch (Cancellation.Cancelled e) { throw e; }
            catch (Exception e) { log.debug("旧证书清理未完成，继续申请"); }
        }
        JsonObject payload = Json.object("csr", csr, "certName", name, "certType", "1");
        if (capability) payload.addProperty("reqSource", "IDE");
        HuaweiApi.successful(api.request("POST", Config.API_CERT_ADD, team, payload, true), "申请证书");
        JsonObject created = api.findCertificate(team, "certName", name);
        if (created == null) throw new IOException("申请后未找到调试证书");
        certificateId = Json.string(created, "id"); certificateObject = Json.string(created, "certObjectId");
        cer = options.work().resolve("auto_debug_" + options.bundle() + ".cer");
        api.download(certificateObject, team, cer);
    }

    private void prepareProfile(JsonObject cached, HapPermissions.Profile previous, HapPermissions.Check plan, boolean preserveIdentity) throws Exception {
        if (capability) step(38, "查询应用信息", () -> {
            if (team.isEmpty()) team = api.team();
            app = api.app(team, options.bundle());
            if (app == null || !Json.string(app, "pureFlag").equals("1")) {
                if (previous != null) throw new IOException("无法按原能力模式更新 Profile，请核对账号和应用");
                capability = false;
                log.warning("未找到对应 HarmonyOS 应用，回退到普通 Test Profile");
            }
        });
        if (previous == null && plan.apl().equals("system_basic") && !capability) {
            plan = permissions.check("normal", Set.of());
            plan.requireGrantable();
        }
        Set<String> requested = new LinkedHashSet<>(plan.required());
        if (previous == null) {
            if (preserveIdentity) step(39, "核对团队调试证书", () -> {
                if (team.isEmpty()) team = api.team();
                if (api.findCertificate(team, "certName", "auto_debug_" + team + ".cer") != null)
                    throw new AgentChecks.Stop("signing_refresh_required", "团队已有同名调试证书，替换可能影响其他应用",
                            "优先指定原签名材料目录。替换证书前需备份并取得授权。", false);
            });
            step(40, "生成密钥对和 CSR", this::generateKeys);
            step(52, "申请证书", () -> certificate(preserveIdentity));
        } else {
            requested.addAll(previous.allowed());
            step(52, "确认原调试证书", () -> {
                var cert = api.findCertificate(team, "certObjectId", certificateObject);
                if (cert == null || Json.string(cert, "id").isBlank())
                    throw new IOException("当前账号没有缓存对应的调试证书，未替换密钥或证书。请核对账号和签名材料");
                certificateId = Json.string(cert, "id");
            });
        }
        if (previous != null && previous.covers(udid)) step(64, "确认调试设备", () -> deviceId = api.deviceId(team, udid));
        else step(64, "注册调试设备", () -> deviceId = api.registerDevice(team, udid, options.deviceType()));
        step(75, previous == null ? "创建调试 Profile" : "保留密钥和证书，更新调试 Profile", () -> provision(requested, cached, previous));
        requestedAcls = requested;
    }

    private void provision(Set<String> requested, JsonObject cached, HapPermissions.Profile previous) throws Exception {
        JsonObject payload = Json.object("certList", List.of(certificateId), "packageName", options.bundle(),
                "deviceList", List.of(deviceId), "provisionName", capability ? "auto_" + options.bundle() : options.bundle(),
                "aclPermissionList", requested);
        if (capability) {
            payload.addProperty("appId", Json.string(app, "appId")); payload.addProperty("provisionType", "1"); payload.addProperty("reqSource", "IDE");
        }
        log.info("申请 Profile ACL（" + requested.size() + "）" + String.join("、", requested));
        JsonObject response = api.request("POST", capability ? Config.API_REAL_PROVISION_ADD : Config.API_TEST_PROVISION_ADD, team, payload, false);
        String code = HuaweiApi.code(response);
        if (code.isBlank()) throw new IOException("创建 Profile 的响应缺少结果码");
        if (!code.equals("0")) {
            String details = response.toString();
            var mentioned = requested.stream().filter(details::contains).toList();
            throw new AgentChecks.Stop("profile_request_rejected", "创建 Profile 失败（" + code + "），请核对账号可申请的调试权限。"
                    + (mentioned.isEmpty() ? "本次请求：" + String.join("、", requested) : "服务端提到的权限：" + String.join("、", mentioned)),
                    "核对服务端错误码和请求的 ACL。未确认原因前不要重复申请或切换能力模式。", false,
                    "service_code", Diagnostics.redact(code), "requested_acls", requested, "mentioned_permissions", mentioned);
        }
        JsonObject target = capability && response.has("provisionInfo") && response.get("provisionInfo").isJsonObject() ? response.getAsJsonObject("provisionInfo") : response;
        String url = Json.string(target, "provisionFileUrl"), id = Json.string(target, "id");
        Path metadata = options.work().resolve("metadata.json");
        Path downloaded = Files.createTempFile(options.work(), "profile-", ".p7b");
        boolean published = false;
        try {
            if (url.isEmpty()) throw new IOException("Profile 响应缺少下载地址");
            api.download(url, team, downloaded);
            var profile = HapPermissions.Profile.parse(Files.readAllBytes(downloaded));
            if (!profile.type().equals("debug") || !profile.bundle().equals(options.bundle()) || !profile.covers(udid))
                throw new IOException("下载的调试 Profile 与包名或目标设备不匹配");
            if (previous != null && (!profile.apl().equals(previous.apl()) || !profile.certificate().equals(previous.certificate())))
                throw new IOException("新 Profile 的 APL 或调试证书发生变化，保留原缓存");
            checked = permissions.check(profile);
            checked.requireGrantable();
            var missing = new LinkedHashSet<>(checked.missing());
            if (previous != null) previous.allowed().stream().filter(name -> !profile.allowed().contains(name)).forEach(missing::add);
            if (!missing.isEmpty()) throw new AgentChecks.Stop("profile_acl_missing",
                    "下载的 Profile 缺少 ACL，未签名。请核对调试权限：" + String.join("、", missing),
                    "对照请求和返回的 ACL，核对权限定义与实际 APL。不要删权限或刷新证书。", false,
                    "apl", profile.apl(), "requested_acls", requested, "missing_acls", missing);
            JsonObject updated;
            if (cached != null) {
                Files.copy(metadata, downloaded.resolveSibling(downloaded.getFileName() + ".previous.json"));
                updated = cached.deepCopy();
                p7b = downloaded;
            } else {
                p7b = options.work().resolve("auto_debug_" + options.bundle() + ".p7b");
                Files.move(downloaded, p7b, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                updated = Json.object("bundle_name", options.bundle(), "p12_path", p12.toString(), "cer_path", cer.toString(),
                        "team_id", team, "cert_object_id", certificateObject, "key_alias", Config.KEY_ALIAS,
                        "requested_enable_capability", options.capability(), "enable_capability", capability);
            }
            updated.addProperty("creation_date", LocalDate.now().toString());
            updated.addProperty("udid", udid);
            updated.addProperty("p7b_path", p7b.toString());
            Json.write(metadata, updated);
            published = true;
            profileRenewed = previous != null;
        } finally {
            if (!published) Files.deleteIfExists(downloaded);
            if (!id.isEmpty()) {
                try { api.request("DELETE", Config.API_PROVISION_DELETE + "?" + Http.form(java.util.Map.of("id", id)), team, Json.object(), false); }
                catch (Cancellation.Cancelled e) { throw e; }
                catch (Exception e) { log.warning("远端 Profile 清理失败: " + e.getMessage()); }
            }
        }
    }

    private void sign(boolean agent) throws Exception {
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
            if (!Arrays.equals(Hap.profile(staged), Files.readAllBytes(p7b)))
                throw new IOException("签名产物未包含已检查的 Profile，未发布文件");
            log.info("产物内嵌 Profile 已核对");
            if (agent) AgentChecks.verify(staged, tools, cancellation);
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
