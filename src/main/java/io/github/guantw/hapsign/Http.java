package io.github.guantw.hapsign;

import com.google.gson.JsonObject;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.stream.Collectors;

final class Http implements AutoCloseable {
    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5))
            .followRedirects(HttpClient.Redirect.NORMAL).build();
    final Cancellation cancellation;
    final Diagnostics log;

    Http(Cancellation cancellation, Diagnostics log) { this.cancellation = cancellation; this.log = log; }

    static String form(Map<String, ?> data) {
        return data.entrySet().stream().map(e -> URLEncoder.encode(e.getKey(), StandardCharsets.UTF_8) + "="
                + URLEncoder.encode(String.valueOf(e.getValue()), StandardCharsets.UTF_8)).collect(Collectors.joining("&"));
    }

    byte[] send(String method, String url, Map<String, String> headers, String body, String type) throws Exception {
        cancellation.check();
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(25));
        headers.forEach(builder::header);
        if (!type.isEmpty()) builder.header("Content-Type", type);
        builder.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
        var pending = client.sendAsync(builder.build(), HttpResponse.BodyHandlers.ofByteArray());
        try {
            HttpResponse<byte[]> response;
            while (true) {
                cancellation.check();
                try { response = pending.get(100, TimeUnit.MILLISECONDS); break; }
                catch (TimeoutException e) { /* Poll cancellation while HTTP is pending. */ }
            }
            cancellation.check();
            log.debug("[http] " + method + " " + builder.build().uri().getHost() + builder.build().uri().getPath()
                    + " status=" + response.statusCode() + " bytes=" + response.body().length);
            if (response.headers().firstValue("Content-Type").orElse("").matches("(?i).*(?:json|text).*") || headers.containsKey("jwtToken"))
                log.sensitive("[http] " + method + " " + url + " headers=" + headers + " body=" + body + " response=" + new String(response.body(), StandardCharsets.UTF_8));
            if (response.statusCode() == 401) throw new TokenExpired();
            if (response.statusCode() < 200 || response.statusCode() >= 300)
                throw new IOException("HTTP " + response.statusCode() + ": " + new String(response.body(), StandardCharsets.UTF_8));
            return response.body();
        } catch (ExecutionException e) {
            throw new IOException("网络请求失败: " + e.getCause().getMessage(), e.getCause());
        } finally { if (!pending.isDone()) pending.cancel(true); }
    }

    String text(String method, String url, Map<String, String> headers, String body, String type) throws Exception {
        return new String(send(method, url, headers, body, type), StandardCharsets.UTF_8);
    }

    JsonObject json(String method, String url, Map<String, String> headers, String body, String type) throws Exception {
        JsonObject data = Json.parseObject(text(method, url, headers, body, type));
        if ("4000".equals(Json.string(data, "code"))
                || data.has("ret") && data.get("ret").isJsonObject() && "4000".equals(Json.string(data.getAsJsonObject("ret"), "code")))
            throw new TokenExpired();
        return data;
    }

    static final class TokenExpired extends IOException { TokenExpired() { super("Token 已失效"); } }
    @Override public void close() { client.close(); }
}
