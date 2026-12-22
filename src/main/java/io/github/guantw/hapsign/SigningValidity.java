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

    static X509Certificate leaf(Path file) throws IOException, CertificateException {
        try (var input = Files.newInputStream(file)) {
            // The CA chain may precede the signing certificate.
            for (var item : CertificateFactory.getInstance("X.509").generateCertificates(input)) {
                var cert = (X509Certificate) item;
                if (cert.getBasicConstraints() < 0) return cert;
            }
        }
        throw new CertificateException("未找到应用签名证书");
    }

    static boolean valid(X509Certificate cert, Instant now) {
        return !now.isBefore(cert.getNotBefore().toInstant()) && now.isBefore(cert.getNotAfter().toInstant());
    }

    static boolean expiring(X509Certificate cert, Instant now) {
        return !reusablePeriod(cert.getNotBefore().toInstant(), cert.getNotAfter().toInstant(), now);
    }

    static boolean reusable(Path certificate, Path profile, Instant now) {
        try {
            return valid(leaf(certificate), now) && reusableProfile(profile, now);
        } catch (IOException | CertificateException e) {
            return false;
        }
    }

    static boolean reusableProfile(Path profile, Instant now) {
        try {
            var validity = profile(Files.readAllBytes(profile)).getAsJsonObject("validity");
            return reusablePeriod(Instant.ofEpochSecond(validity.get("not-before").getAsLong()),
                    Instant.ofEpochSecond(validity.get("not-after").getAsLong()), now);
        } catch (IOException | RuntimeException e) {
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
