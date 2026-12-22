package io.github.guantw.hapsign;

import com.google.gson.JsonObject;
import java.io.ByteArrayOutputStream;
import java.math.BigInteger;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPairGenerator;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Date;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.bouncycastle.asn1.x500.X500Name;
import org.bouncycastle.asn1.x509.BasicConstraints;
import org.bouncycastle.asn1.x509.Extension;
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder;
import org.bouncycastle.cms.CMSProcessableByteArray;
import org.bouncycastle.cms.CMSSignedDataGenerator;
import org.bouncycastle.cms.jcajce.JcaSignerInfoGeneratorBuilder;
import org.bouncycastle.openssl.jcajce.JcaPEMWriter;
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder;
import org.bouncycastle.operator.jcajce.JcaDigestCalculatorProviderBuilder;

final class Fixtures {
    static final String BUNDLE = "com.example.hapsign", UDID = "A1".repeat(32);

    static AppPaths paths(Path home) { return new AppPaths(Map.of(), AppPaths.platformName(), home, home.resolve("user")); }

    static Path hap(Path file, boolean signed) throws Exception {
        var bytes = new ByteArrayOutputStream();
        try (var zip = new ZipOutputStream(bytes)) {
            zip.putNextEntry(new ZipEntry("module.json"));
            zip.write(("""
                    {"app":{"bundleName":"%s"},"module":{"requestPermissions":[{"name":"ohos.permission.INTERNET"},
                    {"name":"ohos.permission.READ_WRITE_USB_DEV"},{"name":"ohos.permission.ACCESS_DDK_USB_SERIAL"}]}}
                    """).formatted(BUNDLE).getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
        byte[] original = bytes.toByteArray();
        if (!signed) { Files.write(file, original); return file; }
        Files.write(file, SignerFixture.withProfile(original, new byte[4])); return file;
    }

    public static class SignerFixture {
        public static void main(String[] args) throws Exception {
            Map<String, String> values = new java.util.HashMap<>();
            for (int i = 1; i + 1 < args.length; i += 2) values.put(args[i], args[i + 1]);
            Path output = Path.of(values.get("-outFile"));
            if (Path.of(values.get("-inFile")).getFileName().toString().equals("fail.hap")) {
                Files.writeString(output, "partial"); System.err.println("fixture signing failure"); System.exit(1);
            }
            Files.write(output, withProfile(Files.readAllBytes(Path.of(values.get("-inFile"))), Files.readAllBytes(Path.of(values.get("-profileFile")))));
        }

        static byte[] withProfile(byte[] original, byte[] profile) {
            int eocd = original.length - 22;
            ByteBuffer buffer = ByteBuffer.wrap(original).order(ByteOrder.LITTLE_ENDIAN);
            int cd = buffer.getInt(eocd + 16);
            byte[] block = new byte[44 + profile.length];
            ByteBuffer footer = ByteBuffer.wrap(block).order(ByteOrder.LITTLE_ENDIAN);
            footer.putInt(0x20000002).putInt(profile.length).putInt(12).put(profile);
            footer.putInt(1).putLong(block.length).putLong(0x676973207061683cL).putLong(0x3e6b636f6c62206eL).putInt(3);
            buffer.putInt(eocd + 16, cd + block.length);
            var output = new ByteArrayOutputStream(); output.write(original, 0, cd); output.writeBytes(block); output.write(original, cd, original.length - cd);
            return output.toByteArray();
        }
    }

    static JsonObject metadata(Path work, boolean capability, boolean requested) throws Exception {
        Files.createDirectories(work);
        Instant now = Instant.now();
        signingMaterials(work, now.minusSeconds(10 * 86400), now.plusSeconds(90 * 86400),
                now.minusSeconds(10 * 86400), now.plusSeconds(90 * 86400));
        JsonObject result = Json.object("creation_date", LocalDate.now().toString(), "bundle_name", BUNDLE, "udid", UDID,
                "enable_capability", capability, "requested_enable_capability", requested);
        for (String type : new String[]{"p12", "cer", "p7b"}) {
            Path file = work.resolve("debug." + type);
            result.addProperty(type + "_path", file.toString());
        }
        Json.write(work.resolve("metadata.json"), result); return result;
    }

    static void signingMaterials(Path work, Instant certificateStart, Instant certificateEnd, Instant profileStart, Instant profileEnd) throws Exception {
        Files.createDirectories(work);
        var generator = KeyPairGenerator.getInstance("EC"); generator.initialize(256);
        var caKey = generator.generateKeyPair(); var key = generator.generateKeyPair();
        var caName = new X500Name("CN=HapSign Test CA");
        var signer = new JcaContentSignerBuilder("SHA256withECDSA").build(caKey.getPrivate());
        var ca = new JcaX509v3CertificateBuilder(caName, BigInteger.ONE, Date.from(Instant.parse("2000-01-01T00:00:00Z")),
                Date.from(Instant.parse("2100-01-01T00:00:00Z")), caName, caKey.getPublic())
                .addExtension(Extension.basicConstraints, true, new BasicConstraints(true)).build(signer);
        var certificate = new JcaX509v3CertificateBuilder(caName, BigInteger.TWO, Date.from(certificateStart), Date.from(certificateEnd),
                new X500Name("CN=HapSign Test Application"), key.getPublic())
                .addExtension(Extension.basicConstraints, true, new BasicConstraints(false)).build(signer);
        try (var writer = new JcaPEMWriter(Files.newBufferedWriter(work.resolve("debug.cer"), StandardCharsets.UTF_8))) {
            writer.writeObject(ca); writer.writeObject(certificate);
        }
        var store = java.security.KeyStore.getInstance("PKCS12");
        char[] password = "123456".toCharArray();
        store.load(null, password);
        var converter = new org.bouncycastle.cert.jcajce.JcaX509CertificateConverter();
        store.setKeyEntry(Config.KEY_ALIAS, key.getPrivate(), password, new java.security.cert.Certificate[]{
                converter.getCertificate(certificate), converter.getCertificate(ca)});
        try (var output = Files.newOutputStream(work.resolve("debug.p12"))) { store.store(output, password); }
        var profile = Json.object("validity", Json.object("not-before", profileStart.getEpochSecond(), "not-after", profileEnd.getEpochSecond()),
                "type", "debug", "bundle-info", Json.object("bundle-name", BUNDLE, "apl", "normal",
                        "development-certificate", java.util.Base64.getEncoder().encodeToString(certificate.getEncoded())),
                "acls", Json.object("allowed-acls", java.util.List.of("ohos.permission.READ_WRITE_USB_DEV")),
                "debug-info", Json.object("device-ids", java.util.List.of(UDID)));
        var cms = new CMSSignedDataGenerator();
        cms.addSignerInfoGenerator(new JcaSignerInfoGeneratorBuilder(new JcaDigestCalculatorProviderBuilder().build()).build(signer, ca));
        cms.addCertificate(ca);
        Files.write(work.resolve("debug.p7b"), cms.generate(new CMSProcessableByteArray(Json.GSON.toJson(profile).getBytes(StandardCharsets.UTF_8)), true).getEncoded());
    }

    static SignPipeline.Options options(Path home, Path input, Path output, boolean capability, String udid) {
        Path state = home.resolve("state");
        return new SignPipeline.Options(input, BUNDLE, "CN", "4", "", udid, state, state.resolve(BUNDLE), home.resolve("signed"), output,
                false, true, false, false, capability, false, false, null, "external", 0, 30, new Certificates.CliPrompt("", ""));
    }
}
