package io.github.guantw.hapsign;

import static org.junit.jupiter.api.Assertions.*;
import com.google.gson.JsonObject;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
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
            assertTrue(pipeline.loadCache()); assertFalse(pipeline.capability);
            SignPipeline mismatched = new SignPipeline(Fixtures.paths(temporary), Fixtures.options(temporary, hap, null, false, "B2".repeat(32)), log, new Cancellation(), null, null);
            assertFalse(mismatched.loadCache());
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
            var pipeline = new SignPipeline(Fixtures.paths(temporary), options, log, new Cancellation(), null, null);
            if (mutation.equals("bundle")) assertThrows(java.io.IOException.class, pipeline::loadCache);
            else assertFalse(pipeline.loadCache());
        }
    }

    @ParameterizedTest
    @CsvSource({"864000,172801,true", "864000,172800,false", "864000,172799,false",
            "172800,86401,true", "172800,86400,true", "172800,86399,false",
            "864000,0,false", "864000,-1,false", "172800,259200,false"})
    void onlyProfilesRequireTwentyPercentAndOneDayRemaining(long lifetime, long remaining, boolean reusable) throws Exception {
        Instant now = Instant.parse("2030-01-01T00:00:00Z");
        Instant start = now.plusSeconds(remaining - lifetime), end = now.plusSeconds(remaining);
        Instant healthyStart = now.minusSeconds(10 * 86400), healthyEnd = now.plusSeconds(90 * 86400);
        for (String material : new String[]{"certificate", "profile"}) {
            Fixtures.signingMaterials(temporary,
                    material.equals("certificate") ? start : healthyStart, material.equals("certificate") ? end : healthyEnd,
                    material.equals("profile") ? start : healthyStart, material.equals("profile") ? end : healthyEnd);
            boolean expected = material.equals("certificate") ? remaining > 0 && remaining <= lifetime : reusable;
            assertEquals(expected, SigningValidity.reusable(temporary.resolve("debug.cer"), temporary.resolve("debug.p7b"), now), material);
        }
    }

    @Test void sameTeamSharesKeysButExistingBundlesKeepTheirCertificate() throws Exception {
        var team = new HuaweiApi.Team("team", "Team");
        var remote = HuaweiApi.debugCertificates(Json.object("certList", List.of(
                Json.object("certType", "1", "id", "1", "certObjectId", "first", "certName", "auto_debug_team.cer"),
                Json.object("certType", 1, "id", "2", "certObjectId", "other", "certName", "Other"),
                Json.object("certType", 2, "id", "3", "certObjectId", "release", "certName", "Release"))));
        Path work = temporary.resolve(Fixtures.BUNDLE);
        var record = Fixtures.metadata(work, false, false);
        record.addProperty("team_id", "team");
        record.addProperty("cert_object_id", "first");
        Json.write(work.resolve("metadata.json"), record);
        var other = Fixtures.metadata(temporary.resolve("identities/other"), false, false);
        other.addProperty("team_id", "another-team");
        other.addProperty("cert_object_id", "other");
        Path otherMetadata = temporary.resolve("identities/other/metadata.json");
        Json.write(otherMetadata, other);
        Certificates.Prompt ask = new Certificates.CliPrompt("", "");
        var one = Certificates.inventory(temporary, team.id(), remote, "", null, "123456");
        assertEquals(2, one.size());
        assertEquals(work.resolve("debug.p12"), Certificates.choose(team, "new", one, "", false, false, ask).local().key());
        assertThrows(AgentChecks.Stop.class, () -> Certificates.choose(team, "new", one, "", false, false,
                new Certificates.CliPrompt("2", "")));
        var change = assertThrows(AgentChecks.Stop.class, () -> Certificates.choose(team, "old", one, "gone", true, false, ask));
        assertEquals("certificate_change_required", Json.string(change.error, "type"));
        other.addProperty("team_id", "team");
        Json.write(otherMetadata, other);
        var both = Certificates.inventory(temporary, team.id(), remote, "", null, "123456");
        var select = assertThrows(AgentChecks.Stop.class, () -> Certificates.choose(team, "new", both, "", false, false, ask));
        assertEquals("certificate_selection_required", Json.string(select.error, "type"));
        var selected = Certificates.choose(team, "new", both, "", false, false, new Certificates.CliPrompt("2", ""));
        assertEquals("other", selected.remote().object());
        assertEquals(selected, Certificates.choose(team, "new", both, "other", true, true, ask));
        other.addProperty("p12_path", Json.string(record, "p12_path"));
        Json.write(otherMetadata, other);
        assertFalse(Certificates.inventory(temporary, team.id(), remote, "", null, "123456").getLast().available());
    }

    @Test void creatingRequiresAConfirmedTeamAndAnAvailableSlot() throws Exception {
        var team = new HuaweiApi.Team("team", "Team");
        assertThrows(java.io.IOException.class, () -> HuaweiApi.debugCertificates(Json.object("code", 1, "certList", List.of())));
        var remote = HuaweiApi.debugCertificates(Json.object("certList", List.of(
                Json.object("certType", 1, "id", "1", "certObjectId", "a", "certName", "Expired", "expireTime", 1600000000000L),
                Json.object("certType", 1, "id", "2", "certObjectId", "b", "certName", "B"),
                Json.object("certType", 1, "id", "3", "certObjectId", "c", "certName", "C"))));
        var full = Certificates.inventory(temporary, team.id(), remote, "", null, "123456");
        var two = full.subList(0, 2);
        var stop = assertThrows(AgentChecks.Stop.class, () -> Certificates.choose(team, "new", two, "", false, false,
                new Certificates.CliPrompt("", "wrong-team")));
        assertEquals("certificate_creation_required", Json.string(stop.error, "type"));
        assertEquals(2, stop.error.get("used").getAsInt());
        assertEquals(Config.CERTIFICATE_PORTAL, Json.string(stop.error, "management_url"));
        Certificates.Prompt authorized = new Certificates.CliPrompt("", "team");
        assertNull(Certificates.choose(team, "new", two, "", false, false, authorized));
        var quota = assertThrows(AgentChecks.Stop.class, () -> Certificates.choose(team, "new", full, "", false, false, authorized));
        assertEquals("certificate_quota_exhausted", Json.string(quota.error, "type"));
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
        Fixtures.signingMaterials(work, now.minusSeconds(10 * 86400), now.plusSeconds(90 * 86400), now.minusSeconds(8 * 86400), now.plusSeconds(2 * 86400));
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
