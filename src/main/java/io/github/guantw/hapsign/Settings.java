package io.github.guantw.hapsign;

import com.google.gson.JsonObject;
import java.io.IOException;
import java.nio.file.Files;
import java.util.Set;

record Settings(String logLevel, String signingStorage, String customSigningDir, String browserMode,
                boolean logSensitiveData, boolean keepSignedHap) {
    static Settings defaults() { return new Settings("INFO", "program", "", "system_controlled", false, true); }

    static Settings load(AppPaths paths) {
        if (!Files.isRegularFile(paths.config())) return defaults();
        try {
            JsonObject object = Json.read(paths.config());
            String level = Json.string(object, "log_level", "INFO").toUpperCase(java.util.Locale.ROOT);
            String storage = Json.string(object, "signing_storage", "program").toLowerCase(java.util.Locale.ROOT);
            String browser = Json.string(object, "browser_mode", "system_controlled").toLowerCase(java.util.Locale.ROOT);
            return new Settings(Set.of("DEBUG", "INFO", "WARNING", "ERROR").contains(level) ? level : "INFO",
                    Set.of("program", "appdata", "custom").contains(storage) ? storage : "program",
                    Json.string(object, "custom_signing_dir"),
                    Set.of("system_controlled", "playwright", "system", "bundled").contains(browser) ? browser : "system_controlled",
                    object.has("log_sensitive_data") && object.get("log_sensitive_data").isJsonPrimitive()
                            && object.getAsJsonPrimitive("log_sensitive_data").isBoolean() && object.get("log_sensitive_data").getAsBoolean(),
                    !object.has("keep_signed_hap") || !object.get("keep_signed_hap").isJsonPrimitive()
                            || !object.getAsJsonPrimitive("keep_signed_hap").isBoolean() || object.get("keep_signed_hap").getAsBoolean());
        } catch (IOException | RuntimeException e) {
            return defaults();
        }
    }

    void save(AppPaths paths) throws IOException {
        Json.write(paths.config(), Json.object("log_level", logLevel, "signing_storage", signingStorage,
                "custom_signing_dir", customSigningDir, "browser_mode", browserMode,
                "log_sensitive_data", logSensitiveData, "keep_signed_hap", keepSignedHap));
    }
}
