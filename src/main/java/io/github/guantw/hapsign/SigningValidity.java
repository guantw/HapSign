package io.github.guantw.hapsign;

import com.google.gson.JsonObject;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.cert.CertificateException;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.time.Duration;
import java.time.Instant;
import org.bouncycastle.cms.CMSException;
import org.bouncycastle.cms.CMSSignedData;

final class SigningValidity {
    static JsonObject profile(byte[] encoded) throws IOException {
        try {
            var content = new CMSSignedData(encoded).getSignedContent();
            if (content == null) throw new IOException("Profile 未附带签名内容");
            var bytes = new ByteArrayOutputStream();
            content.write(bytes);
            return Json.parseObject(bytes.toString(StandardCharsets.UTF_8));
        } catch (CMSException | RuntimeException e) {
            throw new IOException("无法解析签名 Profile", e);
        }
    }

    static boolean reusable(Path certificate, Path profile) {
        return reusable(certificate, profile, Instant.now());
    }

    static boolean reusable(Path certificate, Path profile, Instant now) {
        try (var input = Files.newInputStream(certificate)) {
            boolean foundSigningCertificate = false;
            for (var item : CertificateFactory.getInstance("X.509").generateCertificates(input)) {
                X509Certificate value = (X509Certificate) item;
                // Certificate bundles can put the root CA before the application certificate.
                if (value.getBasicConstraints() >= 0) continue;
                foundSigningCertificate = true;
                if (!reusablePeriod(value.getNotBefore().toInstant(), value.getNotAfter().toInstant(), now)) return false;
            }
            if (!foundSigningCertificate) return false;
            var validity = profile(Files.readAllBytes(profile)).getAsJsonObject("validity");
            return reusablePeriod(Instant.ofEpochSecond(validity.get("not-before").getAsLong()),
                    Instant.ofEpochSecond(validity.get("not-after").getAsLong()), now);
        } catch (IOException | CertificateException | RuntimeException e) {
            return false;
        }
    }

    private static boolean reusablePeriod(Instant start, Instant end, Instant now) {
        if (now.isBefore(start) || !end.isAfter(start)) return false;
        Duration remaining = Duration.between(now, end);
        return remaining.compareTo(Duration.ofDays(1)) >= 0
                && remaining.compareTo(Duration.between(start, end).dividedBy(5)) > 0;
    }
}
