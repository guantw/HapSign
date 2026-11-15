package io.github.guantw.hapsign;

import com.google.gson.JsonObject;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipFile;

final class Hap {
    static Path resolve(AppPaths paths, String value) {
        Path path = paths.path(value);
        if (!path.getFileName().toString().toLowerCase(java.util.Locale.ROOT).endsWith(".hap"))
            throw new IllegalArgumentException("--hap 必须指向 .hap 文件");
        if (!Files.isRegularFile(path)) throw new IllegalArgumentException("HAP 文件不存在: " + path);
        return path;
    }

    static JsonObject module(Path path) throws IOException {
        try (ZipFile zip = new ZipFile(path.toFile())) {
            var entries = zip.entries();
            while (entries.hasMoreElements()) {
                var entry = entries.nextElement();
                if (entry.getName().equalsIgnoreCase("module.json")) {
                    try (var stream = zip.getInputStream(entry)) {
                        return Json.parseObject(new String(stream.readAllBytes(), StandardCharsets.UTF_8));
                    }
                }
            }
        }
        throw new IllegalArgumentException("HAP 文件中未找到 module.json");
    }

    static String bundle(Path path) throws IOException {
        JsonObject module = module(path);
        if (!module.has("app") || !module.get("app").isJsonObject())
            throw new IllegalArgumentException("module.json 中未找到 app.bundleName");
        String bundle = Json.string(module.getAsJsonObject("app"), "bundleName");
        if (bundle.isBlank()) throw new IllegalArgumentException("module.json 中未找到 app.bundleName");
        return bundle;
    }

    static List<String> aclPermissions(Path path) throws IOException {
        JsonObject root = module(path);
        List<String> permissions = new ArrayList<>();
        if (!root.has("module")) return permissions;
        for (var value : Json.array(root.getAsJsonObject("module"), "requestPermissions")) {
            String name = Json.string(value.getAsJsonObject(), "name");
            if (Config.ACL_PERMISSIONS.contains(name)) permissions.add(name);
        }
        return permissions;
    }

    // Presence check only: certificate and Profile validity require verify-app.
    static boolean signed(Path path) {
        try (RandomAccessFile file = new RandomAccessFile(path.toFile(), "r")) {
            long size = file.length();
            if (size < 22) return false;
            byte[] tail = new byte[(int) Math.min(size, 65535 + 22)];
            file.seek(size - tail.length);
            file.readFully(tail);
            ByteBuffer bytes = ByteBuffer.wrap(tail).order(ByteOrder.LITTLE_ENDIAN);
            int offset = tail.length - 22;
            for (; offset >= 0; offset--) {
                if (bytes.getInt(offset) == 0x06054b50
                        && offset + 22 + Short.toUnsignedInt(bytes.getShort(offset + 20)) == tail.length) break;
            }
            if (offset < 0) return false;
            long eocd = size - tail.length + offset;
            if (eocd >= 20) {
                file.seek(eocd - 20);
                if (Integer.reverseBytes(file.readInt()) == 0x07064b50) return false;
            }
            long cdSize = Integer.toUnsignedLong(bytes.getInt(offset + 12));
            long cdOffset = Integer.toUnsignedLong(bytes.getInt(offset + 16));
            if (cdSize == 0xffffffffL || cdOffset == 0xffffffffL || cdOffset < 32 || cdOffset + cdSize != eocd) return false;
            byte[] footer = new byte[32];
            file.seek(cdOffset - 32);
            file.readFully(footer);
            ByteBuffer header = ByteBuffer.wrap(footer).order(ByteOrder.LITTLE_ENDIAN);
            int count = header.getInt();
            long blockSize = header.getLong(), magicLow = header.getLong(), magicHigh = header.getLong();
            int version = header.getInt();
            boolean magic = version >= 3 ? magicLow == 0x676973207061683cL && magicHigh == 0x3e6b636f6c62206eL
                    : magicLow == 0x2067695320504148L && magicHigh == 0x3234206b636f6c42L;
            return magic && count > 0 && count <= 10 && blockSize >= 32 && blockSize <= Math.min(cdOffset, 1024L * 1024 * 1024)
                    && count * 12L <= blockSize - 32;
        } catch (IOException e) { return false; }
    }
}
