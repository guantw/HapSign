package io.github.guantw.hapsign;

import com.google.gson.JsonObject;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.function.Consumer;

final class Authentication implements AutoCloseable {
    final AppPaths paths;
    final Diagnostics log;
    final Cancellation cancellation;
    final Http http;
    final TokenCache cache;
    final Consumer<JsonObject> events;
    boolean fromCache;

    Authentication(AppPaths paths, Path state, Cancellation cancellation, Diagnostics log, Consumer<JsonObject> events) {
        this.paths = paths; this.log = log; this.cancellation = cancellation; this.events = events;
        http = new Http(cancellation, log); cache = new TokenCache(state, paths, log);
    }

    HuaweiApi authenticate(boolean refresh, String browser, String country, int port, int timeout) throws Exception {
        if (refresh) Files.deleteIfExists(cache.path);
        JsonObject token = cache.load();
        fromCache = token != null;
        if (token == null) {
            String temporary = new BrowserLogin(paths, log, cancellation, events).login(browser, port, timeout);
            token = HuaweiApi.exchange(http, temporary, country);
            token.addProperty("creation_date", LocalDate.now().toString());
            if (!cache.save(token)) throw new IOException("认证成功，但 Token 缓存写入失败");
            log.info("登录成功");
        } else log.info("使用缓存的账号认证");
        return new HuaweiApi(http, cache, token);
    }

    JsonObject status() throws IOException {
        JsonObject token = cache.load();
        return Json.object("authenticated", token != null, "cached", token != null,
                "creation_date", token == null ? "" : Json.string(token, "creation_date"), "cache_path", cache.path.toString(),
                "online_verified", false, "cache_format", cache.format());
    }

    @Override public void close() { http.close(); }
}
