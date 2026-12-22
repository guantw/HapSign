package io.github.guantw.hapsign;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

final class HuaweiApi {
    final Http http;
    final TokenCache cache;
    JsonObject token;

    HuaweiApi(Http http, TokenCache cache, JsonObject token) { this.http = http; this.cache = cache; this.token = token; }

    static JsonObject exchange(Http http, String temporary, String country) throws Exception {
        String jwt = http.text("GET", Config.BASE_URL + "/" + Config.TEMP_TOKEN_CHECK_PATH + "?" + Http.form(Map.of(
                "tempToken", temporary, "site", country, "version", Config.LOGIN_PROTOCOL_VERSION, "appid", Config.APP_ID)), Map.of(), null, "").strip();
        JsonObject data = http.json("GET", Config.BASE_URL + "/" + Config.JWT_TOKEN_CHECK_PATH,
                Map.of("jwtToken", jwt, "refresh", "false"), null, "");
        if (!Json.bool(data, "status", false)) throw new Http.TokenExpired();
        String[] parts = jwt.split("\\.");
        if (parts.length < 2) throw new IOException("JWT 格式无效");
        JsonObject claims = Json.parseObject(new String(Base64.getUrlDecoder().decode(parts[1]), StandardCharsets.UTF_8));
        JsonObject user = data.getAsJsonObject("userInfo");
        return Json.object("access_token", Json.string(user, "accessToken"), "refresh_token", Json.string(user, "refreshToken"),
                "user_id", Json.string(claims, "userId"), "user_name", Json.string(claims, "userName"),
                "national_code", Json.string(user, "nationalCode"), "real_name", Json.bool(user, "realName", false), "jwt_token", jwt);
    }

    JsonObject request(String method, String path, String team, JsonObject payload, boolean form) throws Exception {
        for (int attempt = 0; ; attempt++) {
            Map<String, String> headers = new LinkedHashMap<>();
            headers.put("oauth2Token", Json.string(token, "access_token"));
            headers.put("uid", Json.string(token, "user_id"));
            headers.put("User-Agent", Config.USER_AGENT);
            headers.put("Accept-Language", Config.ACCEPT_LANGUAGE);
            if (!team.isEmpty()) headers.put("teamId", team);
            if (path.equals(Config.API_AGREEMENT)) headers.put("accessToken", Json.string(token, "access_token"));
            String url = (path.startsWith("/authrouter/") ? Config.BASE_URL : Config.CLOUD_BASE_URL) + path;
            String body = null, type = "";
            if (payload != null) {
                Map<String, String> values = new LinkedHashMap<>();
                if (form || method.equals("GET")) payload.entrySet().forEach(e -> values.put(e.getKey(), e.getValue().getAsString()));
                if (method.equals("GET")) url += "?" + Http.form(values);
                else { body = form ? Http.form(values) : Json.GSON.toJson(payload); type = form ? "application/x-www-form-urlencoded" : "application/json"; }
            }
            try { return http.json(method, url, headers, body, type); }
            catch (Http.TokenExpired e) {
                if (attempt > 0) throw e;
                http.log.info("Token 失效，正在刷新");
                JsonObject fresh = http.json("GET", Config.BASE_URL + "/" + Config.JWT_TOKEN_CHECK_PATH,
                        Map.of("jwtToken", Json.string(token, "jwt_token"), "refresh", "true"), null, "");
                if (!Json.bool(fresh, "status", false)) throw new Http.TokenExpired();
                token.addProperty("access_token", Json.string(fresh.getAsJsonObject("userInfo"), "accessToken"));
                cache.save(token);
            }
        }
    }

    static String code(JsonObject response) {
        return Json.string(response.has("ret") && response.get("ret").isJsonObject() ? response.getAsJsonObject("ret") : response, "code");
    }

    static void successful(JsonObject response, String operation) throws IOException {
        if (!code(response).equals("0")) throw new IOException(operation + " 失败: " + Json.GSON.toJson(response));
    }

    record Team(String id, String name) {}

    Team team(String bound) throws Exception {
        JsonArray teams = Json.array(request("GET", Config.API_USER_TEAM, "", null, false), "teams");
        for (var item : teams) {
            var team = item.getAsJsonObject();
            String id = Json.string(team, "id");
            if (!id.isBlank() && (bound.isBlank() || bound.equals(id)))
                return new Team(id, Json.string(team, "teamName", Json.string(team, "name", id)));
        }
        throw new IOException(bound.isBlank() ? "未找到任何团队" : "当前账号不属于原签名团队，请核对登录账号");
    }

    JsonObject app(String team, String bundle) throws Exception {
        JsonArray apps = Json.array(request("GET", Config.API_APP_BRIEF_INFO, team, Json.object("packageNames", bundle), true), "appInfos");
        return apps.isEmpty() ? null : apps.get(0).getAsJsonObject();
    }

    record DebugCertificate(String id, String object, String name, Instant expires) {}

    List<DebugCertificate> certificates(String team) throws Exception {
        return debugCertificates(request("GET", Config.API_CERT_LIST, team, null, false));
    }

    static List<DebugCertificate> debugCertificates(JsonObject response) throws IOException {
        if ((!code(response).isBlank() && !code(response).equals("0")) || !response.has("certList")
                || !response.get("certList").isJsonArray())
            throw new IOException("证书列表查询失败，无法确认剩余名额");
        var result = new ArrayList<DebugCertificate>();
        for (var value : response.getAsJsonArray("certList")) {
            var cert = value.getAsJsonObject();
            String type = Json.string(cert, "certType");
            if (List.of("2", "3", "4").contains(type)) continue;
            if (!type.equals("1")) throw new IOException("无法识别列表中的证书类型，无法确认剩余名额");
            String id = Json.string(cert, "id"), object = Json.string(cert, "certObjectId"), name = Json.string(cert, "certName");
            if (id.isBlank() || object.isBlank() || name.isBlank()) throw new IOException("调试证书信息不完整");
            String expiry = Json.string(cert, "expireTime");
            Instant expires = null;
            if (expiry.matches("[0-9]{10}")) expires = Instant.ofEpochSecond(Long.parseLong(expiry));
            if (expiry.matches("[0-9]{13}")) expires = Instant.ofEpochMilli(Long.parseLong(expiry));
            result.add(new DebugCertificate(id, object, name, expires));
        }
        return result;
    }

    void download(String source, String team, Path destination) throws Exception {
        JsonObject response = request("POST", Config.API_REAPPLY_URL, team, Json.object("sourceUrls", source), true);
        JsonArray urls = Json.array(response, "urlsInfo");
        if (urls.isEmpty()) throw new IOException("下载地址为空");
        String url = Json.string(urls.get(0).getAsJsonObject(), "newUrl");
        if (url.isEmpty()) throw new IOException("下载地址缺少 newUrl");
        byte[] bytes = http.send("GET", url, Map.of(), null, "");
        Files.write(destination, bytes);
    }

    String registerDevice(String team, String udid, String type) throws Exception {
        JsonObject response;
        try {
            response = request("POST", Config.API_DEVICE_ADD, team, Json.object("udid", udid, "deviceType", type,
                    "deviceName", "auto_sign_device_No." + System.currentTimeMillis()), true);
        } catch (IOException e) {
            if (!e.getMessage().contains("205389857") && !e.getMessage().contains("205389858")) throw e;
            response = Json.object("code", 0);
        }
        if (!List.of("", "0", "205389857", "205389858").contains(code(response))) successful(response, "注册设备");
        return deviceId(team, udid);
    }

    String deviceId(String team, String udid) throws Exception {
        JsonArray devices = Json.array(request("GET", Config.API_DEVICE_LIST, team,
                Json.object("encodeFlag", "0", "start", "1", "pageSize", "100"), true), "list");
        for (var device : devices) {
            if (udid.equalsIgnoreCase(Json.string(device.getAsJsonObject(), "udid"))) return Json.string(device.getAsJsonObject(), "id");
        }
        throw new IOException("未在调试设备列表中找到目标设备");
    }
}
