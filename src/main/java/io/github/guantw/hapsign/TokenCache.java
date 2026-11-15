package io.github.guantw.hapsign;

import com.google.gson.JsonObject;
import com.sun.jna.platform.win32.Crypt32Util;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.LocalDate;
import java.util.Base64;

final class TokenCache {
    static final String HEADER = "hapsign-token-v1:";
    final Path path;
    final boolean windows;
    final Diagnostics log;

    TokenCache(Path state, AppPaths paths, Diagnostics log) {
        path = state.resolve(".token_cache.json"); windows = paths.platform.equals("windows"); this.log = log;
    }

    JsonObject load() {
        if (!Files.isRegularFile(path)) return null;
        try {
            String raw = Files.readString(path);
            boolean encrypted = raw.startsWith(HEADER);
            if (encrypted && !windows) { log.warning("此缓存为 Windows DPAPI 格式，当前平台需要重新登录"); return null; }
            String payload = encrypted ? new String(Crypt32Util.cryptUnprotectData(Base64.getDecoder().decode(raw.substring(HEADER.length()))), StandardCharsets.UTF_8) : raw;
            JsonObject value = Json.parseObject(payload);
            for (String name : new String[]{"access_token", "user_id", "jwt_token"})
                if (Json.string(value, name).isEmpty()) return null;
            if (windows && !encrypted) save(value);
            return value;
        } catch (java.io.IOException | RuntimeException e) {
            log.warning("Token 缓存无法读取，需要重新登录");
            return null;
        }
    }

    boolean save(JsonObject value) {
        Path temporary = null;
        try {
            Files.createDirectories(path.getParent());
            if (!value.has("creation_date")) value.addProperty("creation_date", LocalDate.now().toString());
            byte[] plain = Json.GSON.toJson(value).getBytes(StandardCharsets.UTF_8);
            byte[] bytes = windows ? (HEADER + Base64.getEncoder().encodeToString(Crypt32Util.cryptProtectData(plain))).getBytes(StandardCharsets.UTF_8) : plain;
            temporary = windows ? Files.createTempFile(path.getParent(), ".token-", ".tmp")
                    : Files.createTempFile(path.getParent(), ".token-", ".tmp", PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));
            Files.write(temporary, bytes);
            Files.move(temporary, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            if (!windows) log.warning("Token 缓存使用仅当前用户可读写的明文文件（0600）");
            return true;
        } catch (java.io.IOException | RuntimeException e) {
            log.warning("Token 缓存保存失败，保留原缓存: " + e.getMessage());
            return false;
        } finally {
            if (temporary != null) {
                try { Files.deleteIfExists(temporary); }
                catch (java.io.IOException e) { log.warning("无法清理 Token 临时文件: " + e.getMessage()); }
            }
        }
    }

    String format() throws java.io.IOException {
        if (!Files.exists(path)) return "missing";
        return Files.readString(path).startsWith(HEADER) ? "dpapi-v1" : windows ? "legacy-plaintext" : "plaintext-json-0600";
    }
}
