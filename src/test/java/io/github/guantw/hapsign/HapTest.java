package io.github.guantw.hapsign;

import static org.junit.jupiter.api.Assertions.*;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class HapTest {
    @TempDir Path temporary;

    @Test void readsIdentityAndFiltersAclWithoutTreatingZipAsSigned() throws Exception {
        Path hap = Fixtures.hap(temporary.resolve("unsigned.hap"), false);
        assertFalse(Hap.signed(hap)); assertEquals(Fixtures.BUNDLE, Hap.bundle(hap));
        Path definitions = temporary.resolve("PermissionDefinitions.json");
        Json.write(definitions, Json.object("definePermissions", List.of(
                Json.object("name", "ohos.permission.INTERNET", "availableLevel", "normal", "provisionEnable", true),
                Json.object("name", "ohos.permission.ACCESS_DDK_USB_SERIAL", "availableLevel", "system_basic", "provisionEnable", true),
                Json.object("name", "ohos.permission.READ_WRITE_USB_DEV", "availableLevel", "system_basic", "provisionEnable", true))));
        var permissions = HapPermissions.read(hap, definitions);
        var normal = permissions.check("normal", java.util.Set.of("ohos.permission.READ_WRITE_USB_DEV"));
        assertEquals(List.of("ohos.permission.READ_WRITE_USB_DEV", "ohos.permission.ACCESS_DDK_USB_SERIAL"), normal.required());
        assertEquals(List.of("ohos.permission.ACCESS_DDK_USB_SERIAL"), normal.missing());
        assertTrue(permissions.check("system_basic", java.util.Set.of()).required().isEmpty());
        assertFalse(Hap.signed(temporary.resolve("missing.hap")));
    }

    @ParameterizedTest @ValueSource(ints = {2, 3}) void detectsBothSigningSchemes(int version) throws Exception {
        Path hap = Fixtures.hap(temporary.resolve("signed.hap"), true);
        byte[] bytes = Files.readAllBytes(hap); ByteBuffer buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
        int cd = buffer.getInt(bytes.length - 6);
        buffer.putInt(cd - 4, version);
        if (version == 2) { buffer.putLong(cd - 20, 0x2067695320504148L); buffer.putLong(cd - 12, 0x3234206b636f6c42L); }
        Files.write(hap, bytes); assertTrue(Hap.signed(hap));
    }

    @ParameterizedTest @ValueSource(strings = {"magic", "countZero", "countTooBig", "arrayOverflow", "blockTooBig", "directory", "zip64"})
    void rejectsMalformedSigningStructures(String mutation) throws Exception {
        Path hap = Fixtures.hap(temporary.resolve("invalid.hap"), true); byte[] bytes = Files.readAllBytes(hap);
        ByteBuffer buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN); int eocd = bytes.length - 22, cd = buffer.getInt(eocd + 16);
        switch (mutation) {
            case "magic" -> buffer.putLong(cd - 20, 0);
            case "countZero" -> buffer.putInt(cd - 32, 0);
            case "countTooBig" -> buffer.putInt(cd - 32, 11);
            case "arrayOverflow" -> buffer.putInt(cd - 32, 2);
            case "blockTooBig" -> buffer.putLong(cd - 28, cd + 1L);
            case "directory" -> buffer.putInt(eocd + 12, 0);
            case "zip64" -> buffer.putInt(eocd - 20, 0x07064b50);
        }
        Files.write(hap, bytes); assertFalse(Hap.signed(hap));
    }

    @Test void ignoresFalseEocdInsideZipComment() throws Exception {
        Path hap = Fixtures.hap(temporary.resolve("comment.hap"), true); byte[] bytes = Files.readAllBytes(hap);
        byte[] result = java.util.Arrays.copyOf(bytes, bytes.length + 28);
        ByteBuffer buffer = ByteBuffer.wrap(result).order(ByteOrder.LITTLE_ENDIAN);
        buffer.putShort(bytes.length - 2, (short) 28); buffer.putInt(bytes.length + 3, 0x06054b50);
        Files.write(hap, result); assertTrue(Hap.signed(hap));
    }
}
