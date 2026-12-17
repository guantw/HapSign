package io.github.guantw.hapsign;

import com.google.gson.JsonObject;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

/** Checks that would otherwise require separate CLI invocations and decisions by the caller. */
final class AgentChecks {
    static final class Stop extends IOException {
        final JsonObject error;

        Stop(String type, String message, Object... details) {
            super(message);
            error = Json.object(details);
            error.addProperty("type", type);
            error.addProperty("message", Diagnostics.redact(java.util.Objects.toString(message, "操作失败")));
        }
    }

    static String physicalSerial(List<JsonObject> targets) throws Stop {
        var candidates = targets.stream().filter(t -> Json.bool(t, "physical_candidate", false))
                .map(t -> Json.string(t, "serial")).toList();
        if (candidates.size() != 1)
            throw new Stop("device_selection_required",
                    candidates.isEmpty() ? "没有已连接的 USB 真机候选，请连接设备或明确指定 --serial"
                            : "已连接多台 USB 设备，请选择目标并指定 --serial", "serials", candidates);
        return candidates.getFirst();
    }

    static void preflight(List<JsonObject> warnings, AppPaths.Toolchain tools, boolean signing, boolean device) throws IOException {
        var decisions = warnings.stream().filter(w -> Json.bool(w, "destructive", false)
                && Json.bool(w, "requires_user_decision", false)).toList();
        if (!decisions.isEmpty())
            throw new Stop("migration_required", "签名材料需要用户确认，请先处理兼容性提示", "migration_warnings", decisions);
        var missing = tools.missing(signing, device, true);
        if (!missing.isEmpty()) throw new Stop("missing_tools", "缺少本次操作需要的工具", "problems", missing);
    }

    static void requireDefinitions(HapPermissions permissions) throws Stop {
        var unknown = permissions.requested().stream().filter(name -> !permissions.definitions().containsKey(name)).toList();
        if (!unknown.isEmpty())
            throw new Stop("unknown_permissions", "请用 --definitions 指定匹配的 SDK 权限定义", "permissions", unknown);
    }

    static HapPermissions.Check checkOriginal(HapPermissions permissions, String bundle, String udid) throws Stop {
        var profile = permissions.embedded();
        if (profile == null || !profile.bundle().equals(bundle))
            throw new Stop("invalid_profile", "原签名 Profile 无法读取或包名不匹配，请核对输入 HAP");
        var check = permissions.check(profile);
        if (!check.blocked().isEmpty() || !check.missing().isEmpty())
            throw new Stop("profile_permissions", "原签名未覆盖必要权限，请核对应用等级和重签授权",
                    "missing_acls", check.missing(), "ungrantable_permissions", check.blocked());
        if (!udid.isEmpty() && profile.type().equals("debug") && !profile.covers(udid))
            throw new Stop("device_mismatch", "原调试签名未包含目标设备，请确认目标或获得重签授权");
        return check;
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
                throw new Stop("verification_failed", "SDK 验签未通过或导出的 Profile 与包内不符，未发布或安装");
        } finally {
            Files.deleteIfExists(profile);
            Files.deleteIfExists(chain);
            Files.deleteIfExists(directory);
        }
    }
}
