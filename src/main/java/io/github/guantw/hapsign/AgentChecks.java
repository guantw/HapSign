package io.github.guantw.hapsign;

import com.google.gson.JsonObject;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/** Checks that would otherwise require separate CLI invocations and decisions by the caller. */
final class AgentChecks {
    static final class Stop extends IOException {
        final JsonObject error;

        Stop(String type, String message, String nextAction, boolean retryable, Object... details) {
            super(message);
            error = Json.object(details);
            error.addProperty("type", type);
            error.addProperty("message", Diagnostics.redact(java.util.Objects.toString(message, "操作失败")));
            error.addProperty("next_action", nextAction);
            error.addProperty("retryable", retryable);
        }
    }

    static String physicalSerial(List<JsonObject> targets) throws Stop {
        var candidates = targets.stream().filter(t -> Json.bool(t, "physical_candidate", false))
                .map(t -> Json.string(t, "serial")).toList();
        if (candidates.size() != 1)
            throw new Stop("device_selection_required",
                    candidates.isEmpty() ? "没有已连接的 USB 真机候选，请连接设备或明确指定 --serial"
                            : "已连接多台 USB 设备，请选择目标并指定 --serial",
                    "核对 USB 连接和授权，目标不唯一时请用户指定设备。", false, "serials", candidates);
        return candidates.getFirst();
    }

    static void preflight(List<JsonObject> warnings, AppPaths.Toolchain tools, boolean signing, boolean device) throws IOException {
        var decisions = warnings.stream().filter(w -> Json.bool(w, "destructive", false)
                && Json.bool(w, "requires_user_decision", false)).toList();
        if (!decisions.isEmpty())
            throw new Stop("migration_required", "签名材料需要用户确认",
                    "核对原签名材料目录和能力模式，迁移或替换前说明影响并取得授权。", false, "migration_warnings", decisions);
        var missing = tools.missing(signing, device, true);
        if (!missing.isEmpty()) throw new Stop("missing_tools", "缺少本次操作需要的工具",
                "用 doctor --json 核对启动器和工具路径，找到完整工具链后再试。", true, "problems", missing);
    }

    static void requireDefinitions(HapPermissions permissions) throws Stop {
        var unknown = permissions.missingDefinitions();
        if (!unknown.isEmpty())
            throw new Stop("unknown_permissions", "当前 SDK 和包内定义未覆盖全部声明权限",
                    "按编译 SDK 版本和权限名查找本机或官方 PermissionDefinitions.json。用 inspect --definitions 确认 missing_definitions 为空后再试。",
                    true, "permissions", unknown, "compile_sdk_version", permissions.compileSdkVersion(),
                    "definitions", permissions.source() == null ? null : permissions.source().toString());
    }

    static HapPermissions.Check checkOriginal(HapPermissions permissions, String bundle, String udid) throws Stop {
        var profile = permissions.embedded();
        if (profile == null || !profile.bundle().equals(bundle))
            throw new Stop("invalid_profile", "原签名 Profile 无法读取或包名不匹配",
                    "核对输入文件和包名，保留原包。", false);
        var check = permissions.check(profile);
        if (!check.blocked().isEmpty() || !check.missing().isEmpty())
            throw new Stop("profile_permissions", "原签名未覆盖必要权限",
                    "核对权限定义和原签名 APL，仅在已获重签授权时使用 --resign。", false,
                    "missing_acls", check.missing(), "ungrantable_permissions", check.blocked());
        if (!udid.isEmpty() && profile.type().equals("debug") && !profile.covers(udid))
            throw new Stop("device_mismatch", "原调试签名未包含目标设备",
                    "核对目标设备，仅在已获重签授权时使用 --resign。", false);
        return check;
    }

    static void addPermissionEvidence(JsonObject error, HapPermissions permissions, HapPermissions.Check profile,
                                      Set<String> requestedAcls, boolean passthrough) {
        var match = Pattern.compile("(?i)\\bPermissionName\\h*[:=]\\h*(\\w+(?:\\.\\w+)+)").matcher(Json.string(error, "message"));
        if (!match.find()) return;
        String name = match.group(1);
        boolean declared = permissions.requested().contains(name);
        var definition = permissions.definitions().get(name);
        boolean granted = profile.allowed().contains(name);
        error.addProperty("permission", name);
        error.addProperty("declared_in_hap", declared);
        // Only declared permissions were looked up. The HAP can supply a definition missing from the SDK.
        error.addProperty("sdk_definition_found", !declared || permissions.source() == null ? null : definition != null && definition.fromSdk());
        error.addProperty("apl", profile.apl());
        error.addProperty("granted_in_profile", granted);
        error.addProperty("profile_source", passthrough ? "input" : requestedAcls == null ? "cache" : "service");
        error.addProperty("profile_reused", requestedAcls == null);
        error.addProperty("requested_from_service", requestedAcls == null ? null : requestedAcls.contains(name));
        error.addProperty("next_action", granted ? "Profile 已列出该 ACL，核对目标系统版本、设备类型和应用等级限制。"
                : "核对 SDK 定义、实际 APL 和本次 ACL 请求。缺少 ACL 不能证明服务端拒绝。");
    }

    static void verify(Path hap, AppPaths.Toolchain tools, Cancellation cancellation) throws Exception {
        Path directory = Files.createTempDirectory("hapsign-verify-");
        Path profile = directory.resolve("profile.p7b"), chain = directory.resolve("chain.cer");
        try {
            // SDK output can include the entire Profile and certificate chain. Keep it out of agent logs.
            Processes.Result result = Processes.run(List.of(tools.java().toString(), "-jar", tools.signer().toString(),
                    "verify-app", "-inFile", hap.toString(), "-outProfile", profile.toString(), "-outCertChain", chain.toString()),
                    Duration.ofMinutes(5), cancellation);
            if (result.code() != 0 || !Files.isRegularFile(chain) || Files.size(chain) == 0 || !Files.isRegularFile(profile)
                    || !java.util.Arrays.equals(Files.readAllBytes(profile), Hap.profile(hap)))
                throw new Stop("verification_failed", "SDK 验签未通过或导出的 Profile 与包内不符，未发布或安装",
                        "检查签名工具和输入文件，保留原包，勿跳过验签。", false);
        } finally {
            Files.deleteIfExists(profile);
            Files.deleteIfExists(chain);
            Files.deleteIfExists(directory);
        }
    }
}
