package io.github.guantw.hapsign;

import static org.junit.jupiter.api.Assertions.*;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.jar.Attributes;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SignPipelineTest {
    @TempDir Path temporary;

    AppPaths tools() throws Exception {
        Path signer = temporary.resolve("fixture-signer.jar"); Manifest manifest = new Manifest();
        manifest.getMainAttributes().put(Attributes.Name.MANIFEST_VERSION, "1.0");
        manifest.getMainAttributes().put(Attributes.Name.MAIN_CLASS, Fixtures.SignerFixture.class.getName());
        String className = Fixtures.SignerFixture.class.getName().replace('.', '/') + ".class";
        try (JarOutputStream jar = new JarOutputStream(Files.newOutputStream(signer), manifest); var bytes = Fixtures.SignerFixture.class.getResourceAsStream("/" + className)) {
            jar.putNextEntry(new JarEntry(className)); assertNotNull(bytes); bytes.transferTo(jar); jar.closeEntry();
        }
        String suffix = AppPaths.platformName().equals("windows") ? ".exe" : "";
        return new AppPaths(Map.of("HAPSIGN_JAVA", Path.of(System.getProperty("java.home"), "bin", "java" + suffix).toString(), "HAPSIGN_HAP_SIGN_TOOL", signer.toString(),
                "HAPSIGN_HDC", temporary.resolve("missing-hdc").toString()), AppPaths.platformName(), temporary, temporary.resolve("user"));
    }

    @Test void cachedSigningRunsWithoutDeviceOrLoginAndCleansOnlyTrackedOutputs() throws Exception {
        Path hap = Fixtures.hap(temporary.resolve("input.hap"), false); var options = Fixtures.options(temporary, hap, null, false, "");
        var metadata = Fixtures.metadata(options.work(), false, false); metadata.addProperty("creation_date", "2000-01-01");
        Json.write(options.work().resolve("metadata.json"), metadata);
        Files.createDirectories(options.outputDirectory()); Path old = options.outputDirectory().resolve("old.hap"), unrelated = options.outputDirectory().resolve("user.hap");
        Files.writeString(old, "previous"); Files.writeString(unrelated, "user-owned");
        Json.write(options.outputDirectory().resolve(".hapsign-signed-haps.json"), Json.object("generated_haps", java.util.List.of("old.hap")));
        AppPaths paths = tools();
        try (Diagnostics log = new Diagnostics(paths, false)) {
            SignPipeline pipeline = new SignPipeline(paths, options, log, new Cancellation(), null, null); pipeline.run();
            assertEquals(Hap.module(hap), Hap.module(pipeline.signedHap)); assertFalse(Files.exists(old)); assertEquals("user-owned", Files.readString(unrelated));
            assertFalse(Files.exists(options.state().resolve(".token_cache.json")));
        }
    }

    @Test void failingSignerKeepsOldOutputAndRemovesPartialStagingFile() throws Exception {
        Path hap = Fixtures.hap(temporary.resolve("input.hap"), false); var options = Fixtures.options(temporary, hap, null, false, "");
        var metadata = Fixtures.metadata(options.work(), false, false); Files.writeString(Path.of(Json.string(metadata, "p12_path")), "fail");
        Files.createDirectories(options.outputDirectory()); Path destination = options.outputDirectory().resolve("input_signed.hap"); Files.writeString(destination, "previous-good-output");
        AppPaths paths = tools();
        try (Diagnostics log = new Diagnostics(paths, false)) {
            SignPipeline pipeline = new SignPipeline(paths, options, log, new Cancellation(), null, null);
            assertThrows(IOException.class, pipeline::run); assertEquals("previous-good-output", Files.readString(destination));
            try (var files = Files.list(options.outputDirectory())) { assertEquals(java.util.List.of(destination), files.toList()); }
        }
    }

    @Test void inputCannotBeUsedAsOutput() throws Exception {
        Path hap = Fixtures.hap(temporary.resolve("input.hap"), true); AppPaths paths = Fixtures.paths(temporary);
        try (Diagnostics log = new Diagnostics(paths, false)) {
            assertThrows(IllegalArgumentException.class, () -> new SignPipeline(paths, Fixtures.options(temporary, hap, hap, false, ""), log, new Cancellation(), null, null));
        }
    }
}
