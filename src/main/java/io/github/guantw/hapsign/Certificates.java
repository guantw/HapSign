package io.github.guantw.hapsign;

import com.google.gson.JsonObject;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.security.cert.X509Certificate;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

final class Certificates {
    static final int LIMIT = 3;
    static final String ROUTE = "登录后选择「开发者管理」→「ID、证书和Profile」→「证书」。";
    static final String GUIDE = "前往 HarmonyOS 开发者中心管理证书\n" + Config.CERTIFICATE_PORTAL + "\n" + ROUTE;

    record Identity(Path key, Path certificate, X509Certificate leaf) {
        static Identity load(Path key, Path certificate, String password) throws IOException, GeneralSecurityException {
            var leaf = SigningValidity.leaf(certificate);
            var store = KeyStore.getInstance("PKCS12");
            try (var input = Files.newInputStream(key)) { store.load(input, password.toCharArray()); }
            var entry = store.getEntry(Config.KEY_ALIAS, new KeyStore.PasswordProtection(password.toCharArray()));
            if (!(entry instanceof KeyStore.PrivateKeyEntry pair) || !pair.getCertificate().getPublicKey().equals(leaf.getPublicKey()))
                throw new IOException("本机私钥库与调试证书不匹配");
            return new Identity(key, certificate, leaf);
        }

        static Identity read(JsonObject record, String password) {
            try {
                return load(Path.of(Json.string(record, "p12_path")), Path.of(Json.string(record, "cer_path")), password);
            } catch (IOException | GeneralSecurityException | RuntimeException e) {
                return null;
            }
        }

        boolean matches(HapPermissions.Profile profile) throws GeneralSecurityException {
            String encoded = profile.certificate().replace("-----BEGIN CERTIFICATE-----", "")
                    .replace("-----END CERTIFICATE-----", "").replaceAll("\\s", "");
            return java.util.Base64.getEncoder().encodeToString(leaf.getEncoded()).equals(encoded);
        }
    }

    record Entry(HuaweiApi.DebugCertificate remote, Identity local, String lifetime, String status) {
        boolean available() { return local != null; }
    }

    static List<Entry> inventory(Path state, String team, List<HuaweiApi.DebugCertificate> remote,
                                 String bound, Identity current, String password) throws IOException {
        Map<String, Identity> identities = new HashMap<>();
        if (current != null && !bound.isBlank()) identities.put(bound, current);
        // New identities are independent of Profile creation. Old bundle directories stay in place.
        for (Path directory : List.of(state.resolve("identities"), state)) {
            if (!Files.isDirectory(directory)) continue;
            try (var children = Files.list(directory)) {
                for (Path child : children.filter(Files::isDirectory).toList()) {
                    var record = Migrations.readMetadata(child.resolve("metadata.json"));
                    if (record == null || !team.equals(Json.string(record, "team_id"))) continue;
                    String object = Json.string(record, "cert_object_id");
                    if (remote.stream().anyMatch(c -> c.object().equals(object)))
                        identities.computeIfAbsent(object, ignored -> Identity.read(record, password));
                }
            }
        }
        var result = new ArrayList<Entry>();
        Instant now = Instant.now();
        for (var cert : remote) {
            Identity identity = identities.get(cert.object());
            Instant expiry = cert.expires();
            if (identity != null) {
                Instant localExpiry = identity.leaf().getNotAfter().toInstant();
                if (expiry == null || localExpiry.isBefore(expiry)) expiry = localExpiry;
            }
            String life = "有效期未知";
            if (expiry != null) {
                long days = Duration.between(now, expiry).toDays();
                life = days == 0 ? "剩余不足 1 天" : "剩余 " + days + " 天";
            }
            if (expiry != null && !expiry.isAfter(now)) {
                result.add(new Entry(cert, null, "已过期 · 尚未废除", "仍占名额"));
            } else if (identity != null && !SigningValidity.valid(identity.leaf(), now)) {
                result.add(new Entry(cert, null, life, "尚未生效"));
            } else if (identity == null) {
                result.add(new Entry(cert, null, life, "本机无匹配私钥"));
            } else {
                result.add(new Entry(cert, identity, life + " · 本机有匹配私钥", "可复用"));
            }
        }
        return result;
    }

    enum Kind {
        CREATE("certificate_creation_required", "申请一张调试证书？"),
        SELECT("certificate_selection_required", "为这个应用选择调试证书"),
        CHANGE("certificate_change_required", "改用其他调试证书？"),
        FULL("certificate_quota_exhausted", "调试证书名额已满"),
        FAILED("certificate_query_failed", "暂时无法查询调试证书");

        final String type, title;
        Kind(String type, String title) { this.type = type; this.title = title; }
    }

    @FunctionalInterface interface Prompt {
        String ask(Decision decision) throws Exception;
        default String selectedId() { return ""; }
    }

    record CliPrompt(String selectedId, String createFor) implements Prompt {
        @Override public String ask(Decision decision) throws AgentChecks.Stop {
            if (decision.kind() == Kind.CREATE && !createFor.isBlank() && createFor.equals(decision.team().id())) return createFor;
            if ((decision.kind() == Kind.SELECT || decision.kind() == Kind.CHANGE)
                    && decision.available().stream().anyMatch(e -> e.remote().id().equals(selectedId))) return selectedId;
            throw decision.stop();
        }
    }

    record Decision(Kind kind, HuaweiApi.Team team, String bundle, List<Entry> entries, String reason, String note) {
        List<Entry> available() { return entries.stream().filter(Entry::available).toList(); }

        AgentChecks.Stop stop() {
            String action = switch (kind) {
                case CREATE -> "仅在用户同意本次申请后，重试原命令并加 --create-certificate " + team.id() + "。";
                case SELECT, CHANGE -> "请用户选择可复用的证书，确认后重试原命令并加 --certificate-id <ID>。";
                case FULL -> "请找回匹配私钥或自行处理闲置证书，再重试。";
                case FAILED -> "请核对登录账号、团队及网络后重新查询。";
            };
            var list = entries.stream().map(e -> Json.object("id", e.remote().id(), "name", e.remote().name(),
                    "lifetime", e.lifetime(), "status", e.status(), "reusable", e.available())).toList();
            return new AgentChecks.Stop(kind.type, kind.title + " " + reason + " " + note, action + "\n" + GUIDE, kind == Kind.FAILED,
                    "bundle_name", bundle, "team_id", team.id(), "team_name", team.name(),
                    "certificates", list, "used", kind == Kind.FAILED ? null : entries.size(), "limit", LIMIT,
                    "management_url", Config.CERTIFICATE_PORTAL, "management_path", ROUTE);
        }
    }

    // Only an explicit confirmation of this team can return the create-new result.
    static Entry choose(HuaweiApi.Team team, String bundle, List<Entry> entries, String bound, boolean existing,
                        boolean keepKey, Prompt prompt) throws Exception {
        List<Entry> usable = entries.stream().filter(Entry::available).toList();
        for (var entry : usable) if (entry.remote().object().equals(bound)) return entry;
        if (!existing && usable.size() == 1 && prompt.selectedId().isBlank()) return usable.getFirst();
        if (!usable.isEmpty()) {
            var decision = existing
                    ? new Decision(Kind.CHANGE, team, bundle, entries, "原证书已无法复用。改用现有证书不会占用新名额。",
                        "密钥可能改变，旧版本可能无法覆盖安装。原签名材料会保留。")
                    : new Decision(Kind.SELECT, team, bundle, entries,
                        (prompt.selectedId().isBlank() ? "多张证书都可用。" : "请核对可用证书的 ID。") + "选定后，此应用下次签名会沿用这张证书。",
                        "只为当前应用创建 Profile，不占用新证书名额。");
            String selected = prompt.ask(decision);
            return usable.stream().filter(e -> e.remote().id().equals(selected)).findFirst()
                    .orElseThrow(Cancellation.Cancelled::new);
        }
        if (entries.size() >= LIMIT) {
            prompt.ask(new Decision(Kind.FULL, team, bundle, entries,
                    "本机暂无可用证书。请找回匹配的私钥，或在官网核实并自行废除闲置证书后重试。",
                    "废除证书不可撤销，关联的 Profile 会一并失效。"));
            throw new Cancellation.Cancelled();
        }
        String reason = existing ? "原证书已无法复用。" + (keepKey ? "将沿用原密钥申请新证书。"
                : "将生成新密钥，可能无法覆盖安装旧版本。") : "此应用首次签名，本机暂无可用证书。";
        if (!entries.isEmpty() && !keepKey) reason += "如有原签名材料，可先找回再试。";
        String cost = entries.size() == LIMIT - 1 ? "最后 1 个名额" : "1 个名额";
        String approved = prompt.ask(new Decision(Kind.CREATE, team, bundle, entries, reason, "本次申请将占用" + cost + "，已有证书会保留。"));
        if (!team.id().equals(approved)) throw new Cancellation.Cancelled();
        return null;
    }
}
