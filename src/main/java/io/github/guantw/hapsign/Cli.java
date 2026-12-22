package io.github.guantw.hapsign;

import com.google.gson.JsonObject;
import picocli.CommandLine;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Model.OptionSpec;
import picocli.CommandLine.Model.PositionalParamSpec;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

final class Cli {
    static final List<String> COMMANDS = List.of("doctor", "inspect", "migrate-cache", "auth", "devices", "sign", "install", "deploy");
    final AppPaths paths;
    final Cancellation cancellation;

    Cli(AppPaths paths, Cancellation cancellation) { this.paths = paths; this.cancellation = cancellation; }

    private static void option(CommandSpec spec, String name, boolean required, String description, String fallback) {
        var builder = OptionSpec.builder(name).type(String.class).required(required).description(description).paramLabel("VALUE");
        if (fallback != null) builder.defaultValue(fallback);
        spec.addOption(builder.build());
    }
    private static void flag(CommandSpec spec, String name, String description) {
        spec.addOption(OptionSpec.builder(name).type(boolean.class).arity("0").description(description).build());
    }

    CommandLine parser() {
        CommandSpec root = CommandSpec.create().name("hapsign").version("hapsign " + Config.VERSION).mixinStandardHelpOptions(true);
        root.usageMessage().description("HarmonyOS HAP 认证、签名与安装。无参数启动桌面界面；--json 输出供自动化调用。");
        Map<String, String> descriptions = Map.of("doctor", "只读检查平台、工具链和路径", "inspect", "只读检查 HAP 和缓存兼容性", "migrate-cache", "迁移已确认类型的旧 Profile 缓存",
                "auth", "账号认证或查看本地认证状态", "devices", "列出 HDC 连接目标", "sign", "签名 HAP，不安装", "install", "安装已签名 HAP", "deploy", "签名并安装 HAP");
        for (String command : COMMANDS) {
            CommandSpec spec = CommandSpec.create().name(command).mixinStandardHelpOptions(true);
            spec.usageMessage().description(descriptions.get(command));
            flag(spec, "--json", "stdout 输出单行 JSON，日志写入 stderr");
            spec.addOption(OptionSpec.builder("-v", "--verbose").type(boolean.class).arity("0").description("显示 DEBUG 日志").build());
            if (List.of("inspect", "migrate-cache", "sign", "install", "deploy").contains(command)) {
                option(spec, "--hap", true, "输入 HAP 路径", null);
                option(spec, "--bundle-name", false, "覆盖 HAP 中的 bundleName", "");
            }
            if (!List.of("devices", "install").contains(command)) option(spec, "--state-dir", false, "Token 和签名材料根目录", paths.state(Settings.load(paths)).toString());
            if (List.of("inspect", "migrate-cache", "sign", "deploy").contains(command)) option(spec, "--work-dir", false, "当前 bundle 的签名材料目录", "");
            if (List.of("doctor", "inspect", "sign", "deploy").contains(command)) option(spec, "--output-dir", false, "签名 HAP 输出目录", paths.output().toString());
            if (List.of("inspect", "sign", "deploy").contains(command)) {
                flag(spec, "--enable-capability", "尝试使用 system_basic Profile");
                flag(spec, "--resign", "对已签名包重新签名，inspect 按重签检查缓存");
            }
            if (List.of("inspect", "sign", "install", "deploy").contains(command))
                option(spec, "--definitions", false, "使用指定 SDK 的 PermissionDefinitions.json 分析权限", "");
            if (List.of("install", "sign", "deploy").contains(command)) {
                flag(spec, "--agent", "合并工具、权限、迁移和 SDK 验签检查，输出精简 JSON");
                option(spec, "--serial", !command.equals("sign"), "目标 HDC 序列号，--agent 下 auto 仅选择唯一已连接 USB 设备", null);
            }
            if (command.equals("sign")) option(spec, "--device-udid", false, "离线提供可信的 64 位设备 UDID", "");
            if (List.of("sign", "deploy").contains(command)) {
                option(spec, "--output", false, "签名 HAP 精确输出路径", "");
                option(spec, "--device-type", false, "签名平台注册的设备类型码", "4");
                flag(spec, "--overwrite-output", "允许覆盖 --output 指定的已有文件");
                flag(spec, "--refresh-token", "重新认证，保留签名材料");
                flag(spec, "--refresh-signing", "更新 Profile，沿用可用的原证书和密钥");
                option(spec, "--certificate-id", false, "按提示确认使用已有调试证书的 ID", "");
                option(spec, "--create-certificate", false, "核对名额并同意新增 1 张调试证书后传入团队 ID", "");
                spec.usageMessage().footer(Certificates.GUIDE);
            }
            if (List.of("auth", "sign", "deploy").contains(command)) {
                option(spec, "--country", false, "账号国家码", "CN");
                String browser = paths.env("HAPSIGN_BROWSER", "auto");
                option(spec, "--browser", false, "auto / external / system / system_controlled / bundled（playwright 为兼容别名）", BrowserLogin.MODES.contains(browser) ? browser : "auto");
                option(spec, "--callback-port", false, "loopback 回调端口，0 自动分配", "0");
                option(spec, "--auth-timeout", false, "授权等待秒数（30–3600）", "600");
                option(spec, "--events", false, "human / json，认证事件写入 stderr", "human");
            }
            if (command.equals("auth")) {
                spec.addPositional(PositionalParamSpec.builder().arity("0..1").defaultValue("login").paramLabel("login|status").build());
                flag(spec, "--refresh", "删除缓存并重新认证");
            }
            if (command.equals("devices")) {
                spec.addPositional(PositionalParamSpec.builder().arity("0..1").defaultValue("list").paramLabel("list").build());
                flag(spec, "--connected-only", "仅列出已连接设备");
            }
            if (command.equals("migrate-cache")) option(spec, "--profile-type", true, "用户确认的 normal / system-basic", null);
            root.addSubcommand(command, spec);
        }
        return new CommandLine(root).setCaseInsensitiveEnumValuesAllowed(false);
    }

    int run(String[] args) {
        boolean json = Arrays.asList(args).contains("--json") || Arrays.asList(args).contains("--agent");
        String command = Arrays.stream(args).filter(COMMANDS::contains).findFirst().orElse("unknown");
        CommandLine parser = parser();
        CommandLine.ParseResult selected;
        try {
            CommandLine.ParseResult parsed = parser.parseArgs(args);
            if (CommandLine.printHelpIfRequested(parsed)) return 0;
            selected = parsed.subcommand();
            if (selected == null) { parser.usage(System.out); return 2; }
            validate(selected);
        } catch (CommandLine.ParameterException | IllegalArgumentException e) {
            failure(command, e.getMessage(), json, "invalid_arguments"); return 2;
        }
        try (Diagnostics log = new Diagnostics(paths, selected.hasMatchedOption("--verbose"))) {
            log.quiet = enabled(selected, "--agent");
            JsonObject output = execute(command, selected, log);
            emit(output, json);
            return Json.bool(output, "ok", false) ? 0 : 1;
        } catch (AgentChecks.Stop e) {
            if (enabled(selected, "--agent") || e.error.has("management_url"))
                emit(Json.object("ok", false, "command", command, "error", e.error), json);
            else failure(command, e.getMessage(), json, "operation_failed");
            return 1;
        } catch (Cancellation.Cancelled e) {
            failure(command, e.getMessage(), json, "cancelled"); return 130;
        } catch (IllegalArgumentException | com.google.gson.JsonParseException | java.util.zip.ZipException e) {
            failure(command, e.getMessage(), json, "invalid_input"); return 2;
        } catch (Exception e) {
            failure(command, e.getMessage(), json, "operation_failed"); return 1;
        }
    }

    private static String value(CommandLine.ParseResult args, String name, String fallback) { return args.matchedOptionValue(name, fallback); }
    private static boolean enabled(CommandLine.ParseResult args, String name) { return args.hasMatchedOption(name); }

    private static void validate(CommandLine.ParseResult args) {
        String command = args.commandSpec().name();
        if (command.equals("install") && enabled(args, "--definitions") && !enabled(args, "--agent"))
            throw new IllegalArgumentException("install 仅在 --agent 下检查 --definitions");
        if (enabled(args, "--serial") && value(args, "--serial", "").isBlank()) throw new IllegalArgumentException("--serial 不能为空");
        if (enabled(args, "--serial") && enabled(args, "--device-udid")) throw new IllegalArgumentException("--serial 与 --device-udid 不能同时使用");
        for (String flag : List.of("--certificate-id", "--create-certificate"))
            if (enabled(args, flag) && value(args, flag, "").isBlank()) throw new IllegalArgumentException(flag + " 不能为空");
        if (enabled(args, "--certificate-id") && enabled(args, "--create-certificate"))
            throw new IllegalArgumentException("--certificate-id 与 --create-certificate 不能同时使用");
        if (enabled(args, "--overwrite-output") && !enabled(args, "--output")) throw new IllegalArgumentException("--overwrite-output 必须与 --output 一起使用");
        if (List.of("auth", "sign", "deploy").contains(command)) {
            int port = Integer.parseInt(value(args, "--callback-port", "0")), timeout = Integer.parseInt(value(args, "--auth-timeout", "600"));
            if (port < 0 || port > 65535) throw new IllegalArgumentException("回调端口必须在 0 到 65535 之间");
            if (timeout < 30 || timeout > 3600) throw new IllegalArgumentException("认证超时必须在 30 到 3600 秒之间");
            if (!BrowserLogin.MODES.contains(value(args, "--browser", "auto"))) throw new IllegalArgumentException("不支持的浏览器模式");
            if (!List.of("human", "json").contains(value(args, "--events", "human"))) throw new IllegalArgumentException("--events 必须是 human 或 json");
        }
        if (command.equals("auth") && !List.of("login", "status").contains(args.matchedPositionalValue(0, "login"))) throw new IllegalArgumentException("auth 操作必须是 login 或 status");
        if (command.equals("devices") && !args.matchedPositionalValue(0, "list").equals("list")) throw new IllegalArgumentException("devices 仅支持 list");
        if (command.equals("migrate-cache") && !List.of("normal", "system-basic").contains(value(args, "--profile-type", ""))) throw new IllegalArgumentException("Profile 类型必须是 normal 或 system-basic");
    }

    private JsonObject execute(String command, CommandLine.ParseResult args, Diagnostics log) throws Exception {
        Path state = paths.path(value(args, "--state-dir", paths.state(Settings.load(paths)).toString()));
        Path output = paths.path(value(args, "--output-dir", paths.output().toString()));
        String serial = value(args, "--serial", "").strip();
        boolean agent = enabled(args, "--agent");
        if (command.equals("doctor")) return doctor(paths, state, output);
        if (command.equals("devices")) {
            List<JsonObject> targets;
            try (Installer installer = new Installer(paths, "", cancellation, log)) { targets = installer.targets(enabled(args, "--connected-only")); }
            return Json.object("ok", true, "command", "devices list", "message", "发现 " + targets.size() + " 个 HDC target", "count", targets.size(),
                    "connected_count", targets.stream().filter(t -> t.get("connected").getAsBoolean()).count(), "targets", targets);
        }
        Consumer<JsonObject> events = event -> {
            if (value(args, "--events", agent ? "json" : "human").equals("json")) System.err.println("HAPSIGN_EVENT=" + Json.GSON.toJson(event));
            else {
                System.err.println("\n请保持 HapSign 运行，并在浏览器中完成华为账号授权。");
                if (Json.string(event, "method").equals("browser")) return;
                if (!Json.string(event, "method").equals("manual_loopback")) {
                    String port = Json.string(event, "callback_port");
                    System.err.println("请先从浏览器所在电脑建立私有回调转发，例如：\n  ssh -N -L 127.0.0.1:" + port + ":127.0.0.1:" + port + " <同一SSH目标>");
                }
                System.err.println("一次性地址（请勿分享）：\n" + Json.string(event, "verification_uri"));
            }
        };
        String browser = value(args, "--browser", paths.env("HAPSIGN_BROWSER", "auto"));
        String country = value(args, "--country", "CN");
        int port = Integer.parseInt(value(args, "--callback-port", "0")), timeout = Integer.parseInt(value(args, "--auth-timeout", "600"));
        if (command.equals("auth")) {
            try (Authentication authentication = new Authentication(paths, state, cancellation, log, events)) {
                boolean status = args.matchedPositionalValue(0, "login").equals("status");
                if (!status) authentication.authenticate(enabled(args, "--refresh"), browser, country, port, timeout);
                JsonObject result = authentication.status();
                result.addProperty("ok", true); result.addProperty("command", status ? "auth status" : "auth");
                result.addProperty("message", Json.bool(result, "authenticated", false) ? "认证缓存可用" : "没有可用的认证缓存");
                if (!status) result.addProperty("from_cache", authentication.fromCache);
                return result;
            }
        }
        Path hap = Hap.resolve(paths, value(args, "--hap", ""));
        String bundle = value(args, "--bundle-name", "");
        if (bundle.isEmpty()) bundle = Hap.bundle(hap);
        String workOption = value(args, "--work-dir", "");
        Path work = workOption.isEmpty() ? state.resolve(bundle) : paths.path(workOption);
        boolean signed = Hap.signed(hap), capability = enabled(args, "--enable-capability");
        JsonObject directories = Json.object("state_dir", state.toString(), "work_dir", work.toString(), "output_dir", output.toString());
        boolean installOnly = command.equals("install");
        if (installOnly && !signed) throw new IllegalArgumentException("install 只接受已签名 HAP；请先 sign 或使用 deploy");
        if (installOnly && !agent) {
            try (Installer installer = new Installer(paths, serial, cancellation, log)) {
                installer.install(hap);
                JsonObject result = installer.inspectBundle(bundle);
                result.addProperty("ok", true); result.addProperty("command", command); result.addProperty("message", "安装成功");
                result.addProperty("serial", serial); result.addProperty("signed_hap", hap.toString()); result.addProperty("installed", true);
                return result;
            }
        }
        if (command.equals("migrate-cache")) {
            JsonObject result = Migrations.migrate(paths, work.resolve("metadata.json"), bundle, value(args, "--profile-type", "normal").equals("system-basic"));
            result.addProperty("ok", true); result.addProperty("command", command); result.addProperty("message", "旧签名缓存元数据迁移完成");
            result.addProperty("platform", paths.platform); result.addProperty("hap", hap.toString()); result.addProperty("bundle_name", bundle);
            result.addProperty("capability_mode", value(args, "--profile-type", "normal")); return result;
        }
        boolean resign = enabled(args, "--resign"), passthrough = signed && !resign;
        Path definitions = enabled(args, "--definitions") ? paths.path(value(args, "--definitions", "")) : paths.permissionDefinitions();
        List<JsonObject> warnings = passthrough ? List.of() : Migrations.warnings(paths, state, work, bundle, capability);
        if (command.equals("inspect")) {
            var permissions = HapPermissions.read(hap, definitions);
            return Json.object("ok", true, "command", command, "message", signed ? "HAP 已有签名块" : "HAP 未签名", "platform", paths.platform,
                    "hap", hap.toString(), "bundle_name", bundle, "signed", signed, "paths", directories, "migration_warnings", warnings,
                    "permissions", permissions.inspect(capability, work));
        }
        boolean deploy = command.equals("deploy") || installOnly;
        if (agent) AgentChecks.preflight(warnings, paths.toolchain(), !passthrough, deploy || !serial.isEmpty());
        warnings.forEach(warning -> log.warning(Json.string(warning, "summary") + "；" + Json.string(warning, "remediation")));
        String exact = value(args, "--output", "");
        var options = new SignPipeline.Options(hap, bundle, country, value(args, "--device-type", "4"), serial, value(args, "--device-udid", ""),
                state, work, output, exact.isEmpty() ? null : paths.path(exact), enabled(args, "--overwrite-output"), true, deploy, resign, capability,
                enabled(args, "--refresh-token"), enabled(args, "--refresh-signing"), definitions, browser, port, timeout,
                new Certificates.CliPrompt(value(args, "--certificate-id", ""), value(args, "--create-certificate", "")));
        SignPipeline pipeline = new SignPipeline(paths, options, log, cancellation, null, events);
        pipeline.run(signed, agent);
        if (agent) {
            JsonObject result = Json.object("ok", true, "command", command, "bundle_name", bundle,
                    "signed_hap", pipeline.signedHap.toString(), "signed", true, "verified", true, "installed", deploy,
                    "input_signed", signed, "resigned", pipeline.resigned, "profile_renewed", pipeline.profileRenewed,
                    "apl", pipeline.checked.apl(), "acl_count", pipeline.checked.required().size());
            if (pipeline.certificateNotice != null) result.addProperty("certificate_notice", pipeline.certificateNotice);
            if (!serial.isEmpty()) result.addProperty("serial", pipeline.serial);
            if (capability && !passthrough) result.addProperty("capability_fallback", !pipeline.capability);
            if (deploy) pipeline.installedBundle.entrySet().forEach(e -> result.add(e.getKey(), e.getValue()));
            return result;
        }
        String action = passthrough ? "沿用原签名" : pipeline.resigned ? "重签" : "签名";
        JsonObject result = Json.object("ok", true, "command", command, "message", action + (deploy ? "并安装成功" : "成功"), "bundle_name", bundle,
                "serial", serial, "input_hap", hap.toString(), "input_signed", signed, "browser_mode", browser,
                "resigned", pipeline.resigned, "profile_renewed", pipeline.profileRenewed,
                "requested_capability_mode", passthrough ? null : capability ? "system-basic" : "normal",
                "capability_mode", passthrough ? null : pipeline.capability ? "system-basic" : "normal", "capability_fallback", !passthrough && capability != pipeline.capability,
                "migration_warnings", warnings, "paths", directories, "signed_hap", pipeline.signedHap.toString(), "installed", deploy);
        if (pipeline.certificateNotice != null) result.addProperty("certificate_notice", pipeline.certificateNotice);
        if (pipeline.checked != null) result.add("profile_check", pipeline.checked.report());
        if (deploy) {
            try (Installer installer = new Installer(paths, serial, cancellation, log)) {
                installer.inspectBundle(bundle).entrySet().forEach(e -> result.add(e.getKey(), e.getValue()));
            }
        }
        return result;
    }

    static JsonObject doctor(AppPaths paths, Path state, Path output) throws java.io.IOException {
        var toolchain = paths.toolchain();
        List<String> signing = toolchain.missing(true, false), device = toolchain.missing(false, true);
        Map<String, Object> tools = new LinkedHashMap<>();
        Map<String, Path> files = new LinkedHashMap<>();
        files.put("java", toolchain.java()); files.put("keytool", toolchain.keytool()); files.put("hap_sign_tool", toolchain.signer()); files.put("hdc", toolchain.hdc());
        files.forEach((name, path) -> tools.put(name, Json.object("path", path.toAbsolutePath().toString(), "exists", Files.isRegularFile(path),
                "executable", Files.isRegularFile(path) && (name.equals("hap_sign_tool") || paths.platform.equals("windows") || Files.isExecutable(path)))));
        return Json.object("ok", signing.isEmpty() && device.isEmpty(), "command", "doctor", "message", "环境诊断完成", "platform", paths.platform,
                "version", Config.VERSION, "features", List.of("agent", "resign", "acl_check", "profile_renewal", "certificate_selection"),
                "architecture", System.getProperty("os.arch"), "java", System.getProperty("java.version"), "toolchain_source", toolchain.source(),
                "paths", Json.object("application_dir", paths.application.toString(), "current_working_dir", System.getProperty("user.dir"), "config_file", paths.config().toString(),
                        "state_dir", state.toString(), "output_dir", output.toString()), "breaking_changes", Migrations.catalog(),
                "capabilities", Json.object("signing", Json.object("ok", signing.isEmpty(), "problems", signing), "device", Json.object("ok", device.isEmpty(), "problems", device)), "tools", tools);
    }

    static void emit(JsonObject value, boolean json) {
        if (json) { System.out.println(Json.GSON.toJson(value)); return; }
        if (value.has("error")) {
            var error = value.getAsJsonObject("error");
            System.err.println("错误: " + Json.string(error, "message"));
            if (error.has("management_url")) {
                if (error.has("used")) System.err.printf("%s · %s · 已使用 %s / %s 个名额%n",
                        Json.string(error, "team_name"), Json.string(error, "bundle_name"),
                        Json.string(error, "used", "未知"), Json.string(error, "limit"));
                for (var item : Json.array(error, "certificates")) {
                    var cert = item.getAsJsonObject();
                    System.err.printf("  %s  ID=%s  %s  %s%n", Json.string(cert, "name"), Json.string(cert, "id"),
                            Json.string(cert, "lifetime"), Json.string(cert, "status"));
                }
                System.err.println(Json.string(error, "next_action"));
            }
            return;
        }
        System.out.println(Json.string(value, "message", "操作完成"));
        if (value.has("permissions")) System.out.println(HapPermissions.describe(value.getAsJsonObject("permissions")));
        for (String name : List.of("bundle_name", "serial", "signed_hap", "cache_path", "provision_type"))
            if (value.has(name) && !Json.string(value, name).isEmpty()) System.out.println(name + "=" + Json.string(value, name));
        if (value.has("targets")) for (var target : value.getAsJsonArray("targets")) {
            JsonObject device = target.getAsJsonObject();
            System.out.println(Json.string(device, "serial") + "\t" + Json.string(device, "transport") + "\t" + Json.string(device, "status") + "\t" + Json.string(device, "host"));
        }
        if (value.has("capabilities")) value.getAsJsonObject("capabilities").entrySet().forEach(e -> {
            for (var problem : Json.array(e.getValue().getAsJsonObject(), "problems")) System.err.println("缺少工具: " + problem.getAsString());
        });
    }

    static void failure(String command, String message, boolean json, String type) {
        emit(Json.object("ok", false, "command", command, "error", Json.object("type", type, "message", Diagnostics.redact(java.util.Objects.toString(message, "操作失败")))), json);
    }
}
