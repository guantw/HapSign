package io.github.guantw.hapsign;

import static org.junit.jupiter.api.Assertions.*;
import com.google.gson.JsonObject;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class StateTest {
    @TempDir Path temporary;

    @Test void settingsRoundTripAndEnvironmentPrecedence() throws Exception {
        AppPaths paths = Fixtures.paths(temporary);
        Settings value = new Settings("DEBUG", "custom", temporary.resolve("custom").toString(), "system", false, false);
        value.save(paths); assertEquals(value, Settings.load(paths)); assertEquals(temporary.resolve("custom"), paths.state(value));
        AppPaths overrides = new AppPaths(Map.of("HAPSIGN_DATA_DIR", temporary.resolve("data").toString(), "HAPSIGN_SIGNING_DIR", temporary.resolve("exact").toString()), AppPaths.platformName(), temporary, temporary);
        assertEquals(temporary.resolve("exact"), overrides.state(value)); assertEquals(temporary.resolve("signed_haps"), overrides.output());
        Files.writeString(paths.config(), "{\"log_sensitive_data\":\"true\",\"keep_signed_hap\":\"false\",\"log_level\":\"nonsense\"}");
        assertFalse(Settings.load(paths).logSensitiveData()); assertTrue(Settings.load(paths).keepSignedHap()); assertEquals("INFO", Settings.load(paths).logLevel());
    }

    @Test void validCacheHonorsRequestedFallbackAndDevice() throws Exception {
        Path hap = Fixtures.hap(temporary.resolve("test.hap"), false); var options = Fixtures.options(temporary, hap, null, true, Fixtures.UDID.toLowerCase());
        Fixtures.metadata(options.work(), false, true);
        try (Diagnostics log = new Diagnostics(Fixtures.paths(temporary), false)) {
            SignPipeline pipeline = new SignPipeline(Fixtures.paths(temporary), options, log, new Cancellation(), null, null);
            assertNotNull(pipeline.cachedMetadata()); assertFalse(pipeline.capability);
            SignPipeline mismatched = new SignPipeline(Fixtures.paths(temporary), Fixtures.options(temporary, hap, null, false, "B2".repeat(32)), log, new Cancellation(), null, null);
            assertNull(mismatched.cachedMetadata());
        }
    }

    @ParameterizedTest @ValueSource(strings = {"bundle", "udid", "mode", "missingMode", "missingFile", "nonBoolean", "invalidCertificate", "invalidProfile"})
    void rejectsIncompatibleSigningMaterial(String mutation) throws Exception {
        Path hap = Fixtures.hap(temporary.resolve("test.hap"), false); var options = Fixtures.options(temporary, hap, null, false, "");
        JsonObject metadata = Fixtures.metadata(options.work(), false, false);
        switch (mutation) {
            case "bundle" -> metadata.addProperty("bundle_name", "com.example.other");
            case "udid" -> metadata.addProperty("udid", "invalid");
            case "mode" -> metadata.addProperty("requested_enable_capability", true);
            case "missingMode" -> metadata.remove("enable_capability");
            case "missingFile" -> Files.delete(Path.of(Json.string(metadata, "p12_path")));
            case "nonBoolean" -> metadata.addProperty("enable_capability", "false");
            case "invalidCertificate" -> Files.writeString(Path.of(Json.string(metadata, "cer_path")), "broken");
            case "invalidProfile" -> Files.writeString(Path.of(Json.string(metadata, "p7b_path")), "broken");
        }
        Json.write(options.work().resolve("metadata.json"), metadata);
        try (Diagnostics log = new Diagnostics(Fixtures.paths(temporary), false)) {
            assertNull(new SignPipeline(Fixtures.paths(temporary), options, log, new Cancellation(), null, null).cachedMetadata());
        }
    }

    @ParameterizedTest
    @CsvSource({"864000,172801,true", "864000,172800,false", "864000,172799,false",
            "172800,86401,true", "172800,86400,true", "172800,86399,false",
            "864000,0,false", "864000,-1,false", "172800,259200,false"})
    void signingValidityUsesEachMaterialsLifetimeAndOneDayFloor(long lifetime, long remaining, boolean reusable) throws Exception {
        Instant now = Instant.parse("2030-01-01T00:00:00Z");
        Instant start = now.plusSeconds(remaining - lifetime), end = now.plusSeconds(remaining);
        Instant healthyStart = now.minusSeconds(10 * 86400), healthyEnd = now.plusSeconds(90 * 86400);
        for (String material : new String[]{"certificate", "profile"}) {
            Fixtures.signingMaterials(temporary,
                    material.equals("certificate") ? start : healthyStart, material.equals("certificate") ? end : healthyEnd,
                    material.equals("profile") ? start : healthyStart, material.equals("profile") ? end : healthyEnd);
            assertEquals(reusable, SigningValidity.reusable(temporary.resolve("debug.cer"), temporary.resolve("debug.p7b"), now), material);
        }
    }

    @Test void cacheMigrationBacksUpBeforeWritingAndIsIdempotent() throws Exception {
        Path state = temporary.resolve("state"), work = state.resolve(Fixtures.BUNDLE), metadataPath = work.resolve("metadata.json");
        JsonObject metadata = Fixtures.metadata(work, false, false); metadata.remove("enable_capability"); metadata.remove("requested_enable_capability");
        metadata.addProperty("creation_date", "2000-01-01"); Json.write(metadataPath, metadata);
        byte[] original = Files.readAllBytes(metadataPath); AppPaths paths = Fixtures.paths(temporary);
        assertTrue(Migrations.warnings(paths, state, work, Fixtures.BUNDLE, false).getFirst().get("migratable").getAsBoolean());
        JsonObject migrated = Migrations.migrate(paths, metadataPath, Fixtures.BUNDLE, false);
        assertTrue(migrated.get("changed").getAsBoolean()); assertArrayEquals(original, Files.readAllBytes(Path.of(Json.string(migrated, "backup"))));
        assertFalse(Migrations.migrate(paths, metadataPath, Fixtures.BUNDLE, false).get("changed").getAsBoolean());
        assertThrows(IllegalArgumentException.class, () -> Migrations.migrate(paths, metadataPath, Fixtures.BUNDLE, true));
        Instant now = Instant.now();
        Fixtures.signingMaterials(work, now.minusSeconds(8 * 86400), now.plusSeconds(2 * 86400), now.minusSeconds(10 * 86400), now.plusSeconds(90 * 86400));
        byte[] migratedMetadata = Files.readAllBytes(metadataPath);
        assertThrows(IllegalArgumentException.class, () -> Migrations.migrate(paths, metadataPath, Fixtures.BUNDLE, false));
        assertArrayEquals(migratedMetadata, Files.readAllBytes(metadataPath));
    }

    @Test void legacyLocationWarningIncludesReusableMaterialsFromEarlierDays() throws Exception {
        AppPaths paths = Fixtures.paths(temporary);
        Path legacy = paths.home.resolve(".hapsign").resolve(Fixtures.BUNDLE), state = temporary.resolve("state");
        JsonObject metadata = Fixtures.metadata(legacy, false, false); metadata.addProperty("creation_date", "2000-01-01");
        Json.write(legacy.resolve("metadata.json"), metadata);
        var warning = Migrations.warnings(paths, state, state.resolve(Fixtures.BUNDLE), Fixtures.BUNDLE, false).getFirst();
        assertEquals("HAPSIGN-BREAKING-003", Json.string(warning, "id"));
        assertEquals("signing_materials", warning.getAsJsonArray("found").get(0).getAsString());
    }

    @Test void publishNeverOverwritesWithoutPermissionAndFailedSourcePreservesDestination() throws Exception {
        Path staged = temporary.resolve("staged"), destination = temporary.resolve("output.hap"); Files.writeString(staged, "new"); Files.writeString(destination, "old");
        assertThrows(java.nio.file.FileAlreadyExistsException.class, () -> SignPipeline.publish(staged, destination, false)); assertEquals("old", Files.readString(destination));
        SignPipeline.publish(staged, destination, true); assertEquals("new", Files.readString(destination)); assertFalse(Files.exists(staged));
        assertThrows(java.io.IOException.class, () -> SignPipeline.publish(staged, destination, true)); assertEquals("new", Files.readString(destination));
    }

    @Test void tokenCacheStaysCompatibleAndCorruptionRequiresLogin() throws Exception {
        AppPaths paths = Fixtures.paths(temporary);
        try (Diagnostics log = new Diagnostics(paths, false)) {
            TokenCache cache = new TokenCache(temporary, paths, log);
            assertTrue(cache.save(Json.object("access_token", "a", "jwt_token", "j", "user_id", "u"))); assertNotNull(cache.load());
            if (!paths.platform.equals("windows")) assertEquals("rw-------", java.nio.file.attribute.PosixFilePermissions.toString(Files.getPosixFilePermissions(cache.path)));
            Files.writeString(cache.path, "{broken"); assertNull(cache.load());
            Files.writeString(cache.path, "{\"access_token\":\"a\",\"user_id\":\"u\"}"); assertNull(cache.load());
            Files.writeString(cache.path, "hapsign-token-v1:broken"); assertNull(cache.load());
        }
    }
}
