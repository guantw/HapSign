package io.github.guantw.hapsign;

import com.google.gson.JsonObject;
import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

final class Fixtures {
    static final String BUNDLE = "com.example.hapsign", UDID = "A1".repeat(32);

    static AppPaths paths(Path home) { return new AppPaths(Map.of(), AppPaths.platformName(), home, home.resolve("user")); }

    static Path hap(Path file, boolean signed) throws Exception {
        var bytes = new ByteArrayOutputStream();
        try (var zip = new ZipOutputStream(bytes)) {
            zip.putNextEntry(new ZipEntry("module.json"));
            zip.write(("{\"app\":{\"bundleName\":\"" + BUNDLE + "\"},\"module\":{\"requestPermissions\":[{\"name\":\"ohos.permission.INTERNET\"},{\"name\":\"ohos.permission.READ_WRITE_USB_DEV\"}]}}").getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
        byte[] original = bytes.toByteArray();
        if (!signed) { Files.write(file, original); return file; }
        int eocd = original.length - 22;
        ByteBuffer buffer = ByteBuffer.wrap(original).order(ByteOrder.LITTLE_ENDIAN);
        int cd = buffer.getInt(eocd + 16);
        byte[] block = new byte[48];
        ByteBuffer footer = ByteBuffer.wrap(block).order(ByteOrder.LITTLE_ENDIAN);
        footer.position(16); footer.putInt(1).putLong(48).putLong(0x676973207061683cL).putLong(0x3e6b636f6c62206eL).putInt(3);
        buffer.putInt(eocd + 16, cd + block.length);
        var output = new ByteArrayOutputStream(); output.write(original, 0, cd); output.write(block); output.write(original, cd, original.length - cd);
        Files.write(file, output.toByteArray()); return file;
    }

    static JsonObject metadata(Path work, boolean capability, boolean requested) throws Exception {
        Files.createDirectories(work);
        JsonObject result = Json.object("creation_date", LocalDate.now().toString(), "bundle_name", BUNDLE, "udid", UDID,
                "enable_capability", capability, "requested_enable_capability", requested);
        for (String type : new String[]{"p12", "cer", "p7b"}) {
            Path file = work.resolve("debug." + type); Files.writeString(file, "fixture"); result.addProperty(type + "_path", file.toString());
        }
        Json.write(work.resolve("metadata.json"), result); return result;
    }

    static SignPipeline.Options options(Path home, Path input, Path output, boolean capability, String udid) {
        Path state = home.resolve("state");
        return new SignPipeline.Options(input, BUNDLE, "CN", "4", "", udid, state, state.resolve(BUNDLE), home.resolve("signed"), output,
                false, true, false, capability, false, false, "external", 0, 30);
    }
}
