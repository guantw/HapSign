package io.github.guantw.hapsign;

import static org.junit.jupiter.api.Assertions.*;
import com.google.gson.JsonObject;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class CliTest {
    @TempDir Path temporary;
    record Result(int code, JsonObject json, String raw) {}

    Result call(String... args) {
        PrintStream original = System.out; var bytes = new ByteArrayOutputStream(); int code;
        try {
            System.setOut(new PrintStream(bytes, true, StandardCharsets.UTF_8));
            code = new Cli(Fixtures.paths(temporary), new Cancellation()).run(args);
        } finally { System.setOut(original); }
        String output = bytes.toString(StandardCharsets.UTF_8);
        assertEquals(1, output.lines().count(), output);
        return new Result(code, Json.parseObject(output), output);
    }

    @Test void inspectIsReadOnlyAndReportsBundle() throws Exception {
        Path hap = Fixtures.hap(temporary.resolve("example.hap"), false);
        Result result = call("inspect", "--hap", hap.toString(), "--json");
        assertEquals(0, result.code); assertEquals(Fixtures.BUNDLE, Json.string(result.json, "bundle_name")); assertFalse(result.json.get("signed").getAsBoolean());
        assertFalse(Files.exists(temporary.resolve("signing_files"))); assertFalse(Files.exists(temporary.resolve("hapsign-config.json")));
    }

    @Test void signAlreadySignedCopiesExactOutputWithoutHdcOrAuthentication() throws Exception {
        Path hap = Fixtures.hap(temporary.resolve("signed.hap"), true), output = temporary.resolve("out/result.hap");
        Result result = call("sign", "--hap", hap.toString(), "--output", output.toString(), "--json");
        assertEquals(0, result.code, result.raw); assertFalse(result.json.get("installed").getAsBoolean());
        assertArrayEquals(Files.readAllBytes(hap), Files.readAllBytes(output));
        assertTrue(result.json.get("capability_mode").isJsonNull());
        assertFalse(Files.exists(temporary.resolve("signing_files")));
        Result refused = call("sign", "--hap", hap.toString(), "--output", output.toString(), "--json");
        assertEquals(2, refused.code); assertArrayEquals(Files.readAllBytes(hap), Files.readAllBytes(output));
        assertEquals(0, call("sign", "--hap", hap.toString(), "--output", output.toString(), "--overwrite-output", "--json").code);
    }

    @ParameterizedTest @ValueSource(strings = {"sign", "install", "deploy"}) void rejectsExplicitEmptyTarget(String command) {
        Result result = call(command, "--hap", "file.hap", "--serial", "   ", "--json");
        assertEquals(2, result.code); assertEquals("invalid_arguments", Json.string(result.json.getAsJsonObject("error"), "type"));
    }

    @ParameterizedTest @ValueSource(strings = {"--callback-port=-1", "--auth-timeout=29", "--browser=unknown", "--events=other"})
    void rejectsInvalidAuthOptions(String option) {
        assertEquals(2, call("auth", option, "--json").code);
    }

    @Test void disallowsAmbiguousTargetAndUnsignedInstall() throws Exception {
        Path hap = Fixtures.hap(temporary.resolve("unsigned.hap"), false);
        assertEquals(2, call("install", "--agent", "--hap", hap.toString(), "--serial", "auto").code);
        assertEquals(2, call("sign", "--hap", hap.toString(), "--serial", "device", "--device-udid", Fixtures.UDID, "--json").code);
        assertEquals(2, call("install", "--hap", hap.toString(), "--serial", "device", "--json").code);
        assertEquals(2, call("sign", "--hap", hap.toString(), "--device-udid", "invalid", "--json").code);
        assertEquals(2, call("--hap", hap.toString(), "--json").code);
    }

    @Test void agentResignReportsDestructiveMigrationBeforeTouchingOutputOrDevice() throws Exception {
        Path hap = Fixtures.hap(temporary.resolve("signed.hap"), true);
        Path work = temporary.resolve("signing_files").resolve(Fixtures.BUNDLE);
        Fixtures.metadata(work, true, true);
        Result result = call("deploy", "--agent", "--resign", "--hap", hap.toString(), "--serial", "auto");
        assertEquals(1, result.code);
        var error = result.json.getAsJsonObject("error");
        assertEquals("migration_required", Json.string(error, "type"));
        assertEquals("capability_mode_mismatch", error.getAsJsonArray("migration_warnings").get(0)
                .getAsJsonObject().getAsJsonArray("reasons").get(0).getAsString());
    }

    @Test void cacheStatusAndReuseDoNotPrintCredentials() throws Exception {
        AppPaths paths = Fixtures.paths(temporary); Path state = paths.state(Settings.defaults());
        try (Diagnostics log = new Diagnostics(paths, false)) {
            assertTrue(new TokenCache(state, paths, log).save(Json.object("access_token", "private-access", "jwt_token", "private-jwt", "user_id", "account", "creation_date", "2000-01-01")));
        }
        Result status = call("auth", "status", "--json");
        assertEquals(0, status.code); assertTrue(status.json.get("authenticated").getAsBoolean()); assertFalse(status.raw.contains("private-"));
        Result reuse = call("auth", "--json");
        assertEquals(0, reuse.code); assertTrue(reuse.json.get("from_cache").getAsBoolean()); assertFalse(reuse.raw.contains("private-"));
    }

    @Test void errorPayloadRedactsCredentials() {
        var bytes = new ByteArrayOutputStream(); PrintStream original = System.out;
        try { System.setOut(new PrintStream(bytes)); Cli.failure("sign", "udid=" + Fixtures.UDID + " accessToken=hidden", true, "operation_failed"); }
        finally { System.setOut(original); }
        assertFalse(bytes.toString().contains(Fixtures.UDID)); assertFalse(bytes.toString().contains("hidden"));
    }
}
