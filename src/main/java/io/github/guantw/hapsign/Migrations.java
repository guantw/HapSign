package io.github.guantw.hapsign;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

final class Migrations {
    static JsonArray catalog() throws IOException {
        try (var input = Migrations.class.getResourceAsStream("/migrations.json")) {
            if (input == null) throw new IOException("缺少兼容性目录");
            return JsonParser.parseReader(new InputStreamReader(input, StandardCharsets.UTF_8)).getAsJsonArray();
        }
    }

    private static Map<String, Path> artifacts(Path metadata, JsonObject value, AppPaths paths) {
        Map<String, Path> result = new LinkedHashMap<>();
        for (String key : List.of("p12_path", "cer_path", "p7b_path")) {
            String raw = Json.string(value, key);
            if (raw.isBlank()) return null;
            Path configured = paths.path(raw), sibling = metadata.getParent().resolve(configured.getFileName());
            Path candidate = Path.of(raw).isAbsolute() && Files.isRegularFile(configured) ? configured : sibling;
            if (!Files.isRegularFile(candidate)) return null;
            result.put(key, candidate.toAbsolutePath().normalize());
        }
        return result;
    }

    private static Boolean booleanField(JsonObject value, String field) {
        var element = value.get(field);
        return element != null && element.isJsonPrimitive() && element.getAsJsonPrimitive().isBoolean() ? element.getAsBoolean() : null;
    }

    static JsonObject readMetadata(Path path) {
        if (!Files.isRegularFile(path)) return null;
        try { return Json.read(path); }
        catch (IOException | RuntimeException e) { return null; }
    }

    static List<JsonObject> warnings(AppPaths paths, Path state, Path work, String bundle, boolean capability) throws IOException {
        List<JsonObject> warnings = new ArrayList<>();
        JsonArray entries = catalog();
        Path legacy = paths.home.resolve(".hapsign");
        if (!state.equals(legacy)) {
            List<String> found = new ArrayList<>();
            if (!Files.isRegularFile(state.resolve(".token_cache.json")) && Files.isRegularFile(legacy.resolve(".token_cache.json"))) found.add("token_cache");
            Path oldMetadata = legacy.resolve(bundle).resolve("metadata.json");
            JsonObject old = readMetadata(oldMetadata);
            if (!Files.isRegularFile(work.resolve("metadata.json")) && old != null && bundle.equals(Json.string(old, "bundle_name"))) {
                Map<String, Path> materials = artifacts(oldMetadata, old, paths);
                if (materials != null && SigningValidity.reusable(materials.get("cer_path"), materials.get("p7b_path"))) found.add("signing_materials");
            }
            if (!found.isEmpty()) {
                JsonObject warning = entries.get(2).getAsJsonObject().deepCopy();
                warning.addProperty("applicable", true); warning.addProperty("destructive", found.contains("signing_materials"));
                warning.addProperty("requires_user_decision", found.contains("signing_materials"));
                warning.addProperty("legacy_state_dir", legacy.toString()); warning.addProperty("selected_state_dir", state.toString());
                warning.add("found", Json.GSON.toJsonTree(found)); warnings.add(warning);
            }
        }
        Path metadata = work.resolve("metadata.json");
        JsonObject value = readMetadata(metadata);
        if (value == null) return warnings;
        Map<String, Path> materials = artifacts(metadata, value, paths);
        if (materials == null || !SigningValidity.reusable(materials.get("cer_path"), materials.get("p7b_path"))) return warnings;
        List<String> reasons = new ArrayList<>();
        Boolean effective = booleanField(value, "enable_capability");
        Boolean requested = value.has("requested_enable_capability") ? booleanField(value, "requested_enable_capability") : effective;
        if (effective == null) reasons.add("missing_capability_mode");
        else if (requested == null) reasons.add("missing_requested_capability_mode");
        else if (effective && !requested) reasons.add("invalid_effective_capability_mode");
        else if (requested != capability) reasons.add("capability_mode_mismatch");
        if (!bundle.equals(Json.string(value, "bundle_name"))) reasons.add("bundle_name_mismatch");
        if (!Diagnostics.validUdid(Json.string(value, "udid"))) reasons.add("invalid_device_udid");
        if (reasons.isEmpty()) return warnings;
        JsonObject warning = entries.get(0).getAsJsonObject().deepCopy();
        warning.addProperty("metadata", metadata.toString()); warning.addProperty("applicable", true); warning.addProperty("requires_user_decision", true);
        warning.add("reasons", Json.GSON.toJsonTree(reasons)); warning.addProperty("migratable", reasons.equals(List.of("missing_capability_mode")));
        warning.addProperty("expected_capability_mode", capability ? "system-basic" : "normal");
        warning.addProperty("cached_capability_mode", requested == null ? "unknown" : requested ? "system-basic" : "normal");
        warning.addProperty("cached_effective_capability_mode", effective == null ? "unknown" : effective ? "system-basic" : "normal");
        warnings.add(warning); return warnings;
    }

    static JsonObject migrate(AppPaths paths, Path metadata, String bundle, boolean capability) throws IOException {
        JsonObject value = Json.read(metadata);
        if (!bundle.equals(Json.string(value, "bundle_name"))) throw new IllegalArgumentException("旧缓存包名与输入 HAP 不匹配");
        if (!Diagnostics.validUdid(Json.string(value, "udid"))) throw new IllegalArgumentException("旧缓存缺少有效设备 UDID");
        Map<String, Path> artifacts = artifacts(metadata, value, paths);
        if (artifacts == null) throw new IllegalArgumentException("旧缓存签名材料缺失");
        if (!SigningValidity.reusable(artifacts.get("cer_path"), artifacts.get("p7b_path")))
            throw new IllegalArgumentException("旧缓存证书或 Profile 已达到刷新阈值，或无法读取有效期，无法迁移复用");
        Boolean effective = booleanField(value, "enable_capability");
        Boolean requested = value.has("requested_enable_capability") ? booleanField(value, "requested_enable_capability") : effective;
        if (effective != null && effective != capability) throw new IllegalArgumentException("缓存已声明其他能力模式，不会自动覆盖");
        if (effective != null && (requested == null || effective && !requested)) throw new IllegalArgumentException("缓存请求能力模式无效");
        if (effective == null) requested = capability;
        JsonObject updated = value.deepCopy();
        updated.addProperty("enable_capability", capability); updated.addProperty("requested_enable_capability", requested);
        artifacts.forEach((key, path) -> updated.addProperty(key, path.toString()));
        boolean changed = !updated.equals(value);
        Path backup = metadata.resolveSibling(metadata.getFileName() + ".pre-capability-migration.bak");
        if (changed) {
            if (!Files.exists(backup)) Files.copy(metadata, backup);
            Json.write(metadata, updated);
        }
        return Json.object("changed", changed, "metadata", metadata.toString(), "backup", changed ? backup.toString() : "", "enable_capability", capability);
    }
}
