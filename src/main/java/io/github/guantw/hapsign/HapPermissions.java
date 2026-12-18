package io.github.guantw.hapsign;

import com.google.gson.JsonObject;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

record HapPermissions(List<String> requested, String compileSdkVersion, Path source, Map<String, Definition> definitions,
                      Profile embedded, String warning) {
    private static final List<String> LEVELS = List.of("normal", "system_basic", "system_core");
    record Definition(int level, boolean provision, boolean fromSdk) {}

    record Profile(String bundle, String apl, Set<String> allowed, List<String> devices, String certificate, String type) {
        static Profile parse(byte[] bytes) throws IOException {
            JsonObject data = SigningValidity.profile(bytes);
            JsonObject info = data.getAsJsonObject("bundle-info");
            if (info == null || !LEVELS.contains(Json.string(info, "apl"))) throw new IOException("Profile 缺少有效的 APL");
            Set<String> allowed = new LinkedHashSet<>();
            if (data.has("acls")) for (var acl : Json.array(data.getAsJsonObject("acls"), "allowed-acls"))
                if (!acl.getAsString().isBlank()) allowed.add(acl.getAsString());
            List<String> devices = new ArrayList<>();
            if (data.has("debug-info")) for (var id : Json.array(data.getAsJsonObject("debug-info"), "device-ids"))
                devices.add(id.getAsString());
            return new Profile(Json.string(info, "bundle-name"), Json.string(info, "apl"), allowed, devices,
                    Json.string(info, "development-certificate"), Json.string(data, "type"));
        }

        boolean covers(String udid) { return devices.stream().anyMatch(udid::equalsIgnoreCase); }
    }

    static HapPermissions read(Path hap, Path source) throws IOException {
        JsonObject root = Hap.module(hap);
        var app = root.get("app");
        String compileSdkVersion = app != null && app.isJsonObject() ? Json.string(app.getAsJsonObject(), "compileSdkVersion") : "";
        JsonObject module = root.has("module") ? root.getAsJsonObject("module") : new JsonObject();
        Set<String> requested = new LinkedHashSet<>();
        for (var value : Json.array(module, "requestPermissions")) {
            String name = Json.string(value.getAsJsonObject(), "name");
            if (name.isBlank()) throw new IllegalArgumentException("requestPermissions 中缺少权限名");
            requested.add(name);
        }
        Map<String, Definition> definitions = new HashMap<>();
        if (source != null) {
            JsonObject sdk = Json.read(source);
            if (!sdk.has("definePermissions")) throw new IllegalArgumentException("请选择 SDK 的 PermissionDefinitions.json");
            collect(sdk, requested, definitions, true);
        }
        collect(module, requested, definitions, false);
        Profile embedded = null;
        String warning = "";
        try {
            byte[] bytes = Hap.profile(hap);
            if (bytes != null) embedded = Profile.parse(bytes);
        } catch (IOException | RuntimeException e) {
            warning = "无法读取原签名 Profile，按包内声明和 SDK 定义分析";
        }
        return new HapPermissions(List.copyOf(requested), compileSdkVersion, source, definitions, embedded, warning);
    }

    private static void collect(JsonObject owner, Set<String> requested, Map<String, Definition> definitions, boolean fromSdk) {
        for (var entry : Json.array(owner, "definePermissions")) {
            var value = entry.getAsJsonObject();
            String name = Json.string(value, "name");
            if (!requested.contains(name)) continue;
            int level = LEVELS.indexOf(Json.string(value, "availableLevel", "normal"));
            if (level >= 0) definitions.putIfAbsent(name, new Definition(level, Json.bool(value, "provisionEnable", false), fromSdk));
        }
    }

    record Check(String apl, Set<String> allowed, List<String> required, List<String> missing, List<String> blocked, List<String> unknown) {
        void requireGrantable() throws IOException {
            if (!blocked.isEmpty()) throw new AgentChecks.Stop("ungrantable_permissions",
                    "APL 为 " + apl + "，以下权限不可通过 ACL 跨级申请，请核对应用等级和 SDK 定义：" + String.join("、", blocked),
                    "核对 SDK 定义与所需应用等级，不要自行切换能力模式或删权限。", false,
                    "apl", apl, "ungrantable_permissions", blocked);
        }

        JsonObject report() {
            return Json.object("apl", apl, "required_acls", required, "missing_acls", missing,
                    "ungrantable_permissions", blocked, "unknown_permissions", unknown);
        }
    }

    Check check(String apl, Set<String> allowed) {
        int level = LEVELS.indexOf(apl);
        List<String> required = new ArrayList<>(), blocked = new ArrayList<>(), unknown = new ArrayList<>();
        for (String name : requested) {
            Definition def = definitions.get(name);
            if (def == null) {
                // Older SDKs may not know an ACL explicitly granted in the input HAP.
                if (embedded != null && embedded.allowed().contains(name)) required.add(name);
                else unknown.add(name);
            } else if (def.level() > level) {
                if (def.provision()) required.add(name);
                else blocked.add(name);
            }
        }
        return new Check(apl, allowed, required, required.stream().filter(name -> !allowed.contains(name)).toList(), blocked, unknown);
    }

    Check check(Profile profile) { return check(profile.apl(), profile.allowed()); }

    List<String> missingDefinitions() {
        return requested.stream().filter(name -> !definitions.containsKey(name)).toList();
    }

    JsonObject inspect(boolean capability, Path work) {
        Check analysis = embedded == null ? check(capability ? "system_basic" : "normal", Set.of()) : check(embedded);
        JsonObject report = analysis.report();
        report.add("requested_permissions", Json.GSON.toJsonTree(requested));
        report.addProperty("compile_sdk_version", compileSdkVersion);
        report.addProperty("definitions", source == null ? null : source.toString());
        report.add("missing_definitions", Json.GSON.toJsonTree(missingDefinitions()));
        report.addProperty("profile_read", embedded != null);
        if (embedded != null) {
            report.add("allowed_acls", Json.GSON.toJsonTree(embedded.allowed()));
            report.addProperty("device_count", embedded.devices().size());
        }
        if (!warning.isEmpty()) report.addProperty("warning", warning);
        var cached = Migrations.readMetadata(work.resolve("metadata.json"));
        if (cached != null) {
            try {
                var profile = Profile.parse(Files.readAllBytes(Path.of(Json.string(cached, "p7b_path"))));
                report.add("cached_profile", check(profile).report());
            } catch (IOException | RuntimeException e) {
                report.addProperty("cache_warning", "缓存 Profile 无法读取");
            }
        }
        return report;
    }

    static String describe(JsonObject report) {
        var text = new StringBuilder("应用声明 ").append(Json.array(report, "requested_permissions").size())
                .append(" 项权限，").append(Json.bool(report, "profile_read", false) ? "原签名" : "预计")
                .append(" APL 为 ").append(Json.string(report, "apl"));
        text.append("\n权限定义  ").append(Json.string(report, "definitions", "未找到 SDK 的 PermissionDefinitions.json"));
        if (report.has("warning")) text.append("\n").append(Json.string(report, "warning"));
        if (report.has("cache_warning")) text.append("\n").append(Json.string(report, "cache_warning"));
        if (report.has("cached_profile")) {
            var cached = report.getAsJsonObject("cached_profile");
            var missing = Json.array(cached, "missing_acls");
            text.append("\n缓存 Profile（").append(Json.string(cached, "apl")).append("）缺少 ").append(missing.size()).append(" 项 ACL");
            for (var name : missing) text.append("\n  ").append(name.getAsString());
        }
        String[] fields = {"required_acls", "missing_acls", "ungrantable_permissions", "unknown_permissions", "allowed_acls", "requested_permissions"};
        String[] labels = {"需要 ACL", "原签名缺少", "不可通过 ACL 申请", "未识别，请选择匹配的 SDK 权限定义", "原签名已有 ACL", "全部声明"};
        for (int i = 0; i < fields.length; i++) {
            if (i == 1 && !Json.bool(report, "profile_read", false)) continue;
            var values = Json.array(report, fields[i]);
            if (values.isEmpty() && i > 0) continue;
            text.append("\n\n").append(labels[i]).append("（").append(values.size()).append("）");
            for (var name : values) text.append("\n  ").append(name.getAsString());
        }
        return text.toString();
    }
}
