package io.github.guantw.hapsign;

import com.google.gson.JsonObject;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.awt.Desktop;
import java.awt.GraphicsEnvironment;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.regex.Pattern;

final class BrowserLogin {
    static final List<String> MODES = List.of("auto", "external", "system", "system_controlled", "playwright", "bundled");
    final AppPaths paths;
    final Diagnostics log;
    final Cancellation cancellation;
    final Consumer<JsonObject> events;

    BrowserLogin(AppPaths paths, Diagnostics log, Cancellation cancellation, Consumer<JsonObject> events) {
        this.paths = paths; this.log = log; this.cancellation = cancellation; this.events = events;
    }

    String login(String mode, int port, int timeout) throws Exception {
        if (!MODES.contains(mode)) throw new IllegalArgumentException("不支持的浏览器模式: " + mode);
        if (port < 0 || port > 65535 || timeout <= 0) throw new IllegalArgumentException("回调端口或超时无效");
        String csrf = UUID.randomUUID().toString().replace("-", "");
        var result = new CompletableFuture<String>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", port), 0);
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            server.setExecutor(executor);
            server.createContext("/", exchange -> callback(exchange, csrf, result));
            server.start();
            int activePort = server.getAddress().getPort();
            String loginUrl = Config.BASE_URL + "/" + Config.LOGIN_AUTH_PATH + "?" + Http.form(Map.of("port", activePort, "appid", Config.APP_ID, "code", csrf));
            String environment = !paths.env("SSH_CONNECTION", "").isEmpty() || !paths.env("SSH_TTY", "").isEmpty() ? "ssh"
                    : !paths.env("CI", "").isEmpty() || GraphicsEnvironment.isHeadless() ? "headless" : "desktop";
            log.info("等待华为账号授权，回调端口 " + activePort);
            try {
                cancellation.check();
                if (mode.equals("external") || mode.equals("auto") && !environment.equals("desktop")) {
                    external(loginUrl, activePort, timeout, environment, environment);
                    return await(result, timeout);
                }
                if (log.quiet && events != null)
                    events.accept(Json.object("event", "auth_required", "method", "browser", "expires_in", timeout));
                if (mode.equals("system")) {
                    openSystem(loginUrl);
                    return await(result, timeout);
                }
                try (ManagedBrowser browser = new ManagedBrowser(mode)) {
                    browser.navigate(loginUrl);
                    return await(result, timeout);
                } catch (BrowserUnavailable e) {
                    if (result.isDone()) return await(result, timeout);
                    if (!mode.equals("auto")) throw e;
                    log.warning("受控浏览器不可用，尝试系统浏览器");
                    try { openSystem(loginUrl); }
                    catch (IOException e2) { external(loginUrl, activePort, timeout, environment, "browser_unavailable"); }
                    return await(result, timeout);
                } catch (IOException e) {
                    if (!result.isDone()) throw e;
                    log.warning("授权回调已完成，浏览器清理异常: " + e.getMessage());
                    return await(result, timeout);
                }
            } finally { server.stop(0); }
        }
    }

    private void external(String url, int port, int timeout, String environment, String reason) {
        JsonObject event = Json.object("event", "auth_required", "method", environment.equals("ssh") ? "ssh_loopback"
                : environment.equals("headless") ? "loopback_forwarding" : "manual_loopback", "reason", reason,
                "verification_uri", url, "callback_host", "127.0.0.1", "callback_port", port, "expires_in", timeout);
        if (events != null) events.accept(event);
        else System.err.println("请在浏览器中打开一次性授权地址：\n" + url);
    }

    private void openSystem(String url) throws Exception {
        if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
            Desktop.getDesktop().browse(URI.create(url)); return;
        }
        List<String> command = switch (paths.platform) {
            case "macos" -> List.of("/usr/bin/open", url);
            case "windows" -> List.of("rundll32", "url.dll,FileProtocolHandler", url);
            default -> List.of(paths.command(paths.env("WSL_DISTRO_NAME", "").isEmpty() ? "xdg-open" : "wslview").toString(), url);
        };
        Processes.run(command, Duration.ofSeconds(15), cancellation).requireSuccess("打开系统浏览器");
    }

    private <T> T await(CompletableFuture<T> future, int seconds) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(seconds);
        while (true) {
            cancellation.check();
            try { return future.get(100, TimeUnit.MILLISECONDS); }
            catch (TimeoutException e) {
                if (System.nanoTime() >= deadline) throw new IOException("等待浏览器授权或响应超时（" + seconds + " 秒）");
            } catch (java.util.concurrent.ExecutionException e) {
                throw new IOException(e.getCause().getMessage(), e.getCause());
            }
        }
    }

    static Map<String, String> query(String text) {
        Map<String, String> result = new LinkedHashMap<>();
        if (text == null || text.isEmpty()) return result;
        for (String pair : text.split("&")) {
            String[] bits = pair.split("=", 2);
            result.put(URLDecoder.decode(bits[0], StandardCharsets.UTF_8), bits.length == 2 ? URLDecoder.decode(bits[1], StandardCharsets.UTF_8) : "");
        }
        return result;
    }

    static Map<String, String> decode(byte[] bytes, String type) {
        String body = new String(bytes, StandardCharsets.UTF_8);
        Map<String, String> values = new LinkedHashMap<>();
        if (type.toLowerCase(java.util.Locale.ROOT).contains("application/json")) {
            JsonObject data = Json.parseObject(body);
            if (data.has("data") && data.get("data").isJsonObject()) data = data.getAsJsonObject("data");
            data.entrySet().forEach(e -> {
                var value = e.getValue();
                if (value.isJsonArray() && !value.getAsJsonArray().isEmpty()) value = value.getAsJsonArray().get(value.getAsJsonArray().size() - 1);
                if (value.isJsonPrimitive()) values.put(e.getKey(), value.getAsString());
            });
        } else if (body.startsWith("--")) {
            String boundary = body.lines().findFirst().orElse("").strip();
            Pattern name = Pattern.compile("(?i)content-disposition:[^\r\n]*\\bname=\"([^\"]+)\"");
            for (String part : body.split(Pattern.quote(boundary))) {
                int headerEnd = part.indexOf("\r\n\r\n");
                if (headerEnd < 0) continue;
                var match = name.matcher(part.substring(0, headerEnd));
                if (match.find()) {
                    String value = part.substring(headerEnd + 4);
                    if (value.endsWith("\r\n")) value = value.substring(0, value.length() - 2);
                    values.put(match.group(1), value);
                }
            }
        } else values.putAll(query(body));
        return values;
    }

    static void callback(HttpExchange exchange, String csrf, CompletableFuture<String> result) throws IOException {
        try (exchange) {
            var headers = exchange.getResponseHeaders();
            String origin = exchange.getRequestHeaders().getFirst("Origin");
            headers.set("Content-Type", "text/plain; charset=utf-8");
            headers.set("Access-Control-Allow-Origin", origin == null ? "*" : origin);
            if (origin != null) { headers.set("Access-Control-Allow-Credentials", "true"); headers.set("Vary", "Origin"); }
            headers.set("Access-Control-Allow-Methods", "GET, POST, OPTIONS");
            String requested = exchange.getRequestHeaders().getFirst("Access-Control-Request-Headers");
            headers.set("Access-Control-Allow-Headers", requested == null ? "Content-Type" : requested);
            headers.set("Access-Control-Allow-Private-Network", "true");
            headers.set("Cache-Control", "no-store");
            if (exchange.getRequestMethod().equals("OPTIONS")) { exchange.sendResponseHeaders(204, -1); return; }
            if (!List.of("GET", "POST").contains(exchange.getRequestMethod())) { exchange.sendResponseHeaders(405, -1); return; }
            Map<String, String> values;
            try {
                if (exchange.getRequestMethod().equals("POST")) {
                    byte[] body = exchange.getRequestBody().readNBytes(65537);
                    if (body.length > 65536) { exchange.sendResponseHeaders(413, -1); return; }
                    values = decode(body, java.util.Objects.toString(exchange.getRequestHeaders().getFirst("Content-Type"), ""));
                    query(exchange.getRequestURI().getRawQuery()).forEach(values::putIfAbsent);
                } else values = query(exchange.getRequestURI().getRawQuery());
            } catch (IllegalArgumentException | com.google.gson.JsonParseException e) {
                exchange.sendResponseHeaders(400, -1); return;
            }
            int status = 200;
            String message = "HapSign callback server is ready";
            String complete = null, error = null;
            if (values.containsKey("tempToken") || values.containsKey("code") || exchange.getRequestMethod().equals("POST")) {
                if (!MessageDigest.isEqual(csrf.getBytes(StandardCharsets.UTF_8), values.getOrDefault("code", "").getBytes(StandardCharsets.UTF_8))) {
                    status = 400; message = "invalid csrf code";
                } else if (values.getOrDefault("tempToken", "").isEmpty()) {
                    status = 400; error = List.of("quit", "access_denied").contains(values.getOrDefault("quit", "")) ? "用户取消了华为账号授权" : "登录回调缺少 tempToken";
                    message = error;
                } else {
                    complete = values.get("tempToken"); status = 302; message = "授权成功，可返回 HapSign";
                    headers.set("Location", Config.BASE_URL + "/" + Config.LOGIN_SUCCESS_PATH);
                }
            }
            byte[] response = message.getBytes(StandardCharsets.UTF_8);
            try { exchange.sendResponseHeaders(status, response.length); exchange.getResponseBody().write(response); }
            finally {
                if (complete != null) result.complete(complete);
                if (error != null) result.completeExceptionally(new IOException(error));
            }
        }
    }

    List<Path> browserCandidates(String mode) {
        List<Path> system = new ArrayList<>(), bundled = new ArrayList<>();
        String override = paths.env("HAPSIGN_BROWSER_EXECUTABLE", "");
        if (!override.isEmpty()) return List.of(paths.path(override));
        Path browserRoot = paths.resources().resolve("browser");
        bundled.add(browserRoot.resolve(paths.platform.equals("macos") ? "Chromium.app/Contents/MacOS/Chromium" : paths.platform.equals("windows") ? "chrome.exe" : "chrome"));
        if (paths.platform.equals("macos")) {
            system.add(Path.of("/Applications/Microsoft Edge.app/Contents/MacOS/Microsoft Edge"));
            system.add(Path.of("/Applications/Google Chrome.app/Contents/MacOS/Google Chrome"));
        } else if (paths.platform.equals("windows")) {
            for (String root : List.of("ProgramFiles(x86)", "ProgramFiles", "LOCALAPPDATA")) {
                String value = paths.env(root, "");
                if (!value.isEmpty()) {
                    system.add(Path.of(value, "Microsoft", "Edge", "Application", "msedge.exe"));
                    system.add(Path.of(value, "Google", "Chrome", "Application", "chrome.exe"));
                }
            }
        } else {
            for (String name : List.of("microsoft-edge", "google-chrome", "chromium", "chromium-browser")) system.add(paths.command(name));
        }
        List<Path> candidates = new ArrayList<>();
        boolean preferBundled = mode.equals("bundled") || mode.equals("playwright");
        candidates.addAll(preferBundled ? bundled : system);
        candidates.addAll(preferBundled ? system : bundled);
        return candidates;
    }

    final class ManagedBrowser implements AutoCloseable, WebSocket.Listener {
        private Path profile;
        private Process process;
        private HttpClient client;
        private WebSocket socket;
        private final AtomicInteger counter = new AtomicInteger();
        private final Map<Integer, CompletableFuture<JsonObject>> replies = new ConcurrentHashMap<>();
        private final StringBuilder incoming = new StringBuilder();

        ManagedBrowser(String mode) throws Exception {
            List<Path> candidates = browserCandidates(mode).stream().filter(Files::isRegularFile).toList();
            String failure = "未找到 Edge/Chrome；请安装浏览器或使用 --browser external";
            for (Path executable : candidates) {
                profile = Files.createTempDirectory("hapsign-browser-");
                boolean ready = false;
                try {
                process = new ProcessBuilder(executable.toString(), "--user-data-dir=" + profile, "--remote-debugging-port=0",
                        "--no-first-run", "--no-default-browser-check", "--disable-sync", "--disable-blink-features=AutomationControlled", "about:blank")
                        .redirectError(ProcessBuilder.Redirect.DISCARD).redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
                Path active = profile.resolve("DevToolsActivePort");
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);
                while (!Files.isRegularFile(active) && process.isAlive() && System.nanoTime() < deadline) {
                    cancellation.check(); Thread.sleep(100);
                }
                if (!Files.isRegularFile(active)) throw new BrowserUnavailable("受控浏览器未能启动调试接口");
                List<String> lines = Files.readAllLines(active);
                if (lines.size() < 2) throw new BrowserUnavailable("浏览器调试地址无效");
                client = HttpClient.newHttpClient();
                socket = await(client.newWebSocketBuilder().connectTimeout(Duration.ofSeconds(5))
                        .buildAsync(URI.create("ws://127.0.0.1:" + lines.get(0) + lines.get(1)), this), 10);
                ready = true;
                return;
                } catch (IOException e) { failure = e.getMessage(); log.debug("浏览器启动失败，尝试下一候选: " + executable.getFileName()); }
                finally { if (!ready) close(); }
            }
            throw new BrowserUnavailable(failure);
        }

        void navigate(String url) throws Exception {
            try { command("Browser.grantPermissions", Json.object("permissions", List.of("localNetworkAccess"), "origin", Config.BASE_URL)); }
            catch (IOException e) { log.debug("浏览器未支持本地网络预授权，继续使用回调预检"); }
            try { command("Target.createTarget", Json.object("url", url)); }
            catch (IOException e) { throw new BrowserUnavailable(e.getMessage()); }
        }

        JsonObject command(String method, JsonObject params) throws Exception {
            int id = counter.incrementAndGet();
            var reply = new CompletableFuture<JsonObject>(); replies.put(id, reply);
            try {
                socket.sendText(Json.GSON.toJson(Json.object("id", id, "method", method, "params", params)), true);
                JsonObject value = await(reply, 10);
                if (value.has("error")) throw new IOException("浏览器接口 " + method + " 失败: " + Json.string(value.getAsJsonObject("error"), "message"));
                return value;
            } finally { replies.remove(id); }
        }

        @Override public void onOpen(WebSocket webSocket) { webSocket.request(1); }
        @Override public CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
            incoming.append(data);
            if (last) {
                JsonObject message = Json.parseObject(incoming.toString()); incoming.setLength(0);
                if (message.has("id")) {
                    var reply = replies.get(message.get("id").getAsInt());
                    if (reply != null) reply.complete(message);
                }
            }
            webSocket.request(1); return null;
        }
        @Override public void onError(WebSocket webSocket, Throwable error) { replies.values().forEach(f -> f.completeExceptionally(error)); }
        @Override public CompletionStage<?> onClose(WebSocket webSocket, int statusCode, String reason) {
            replies.values().forEach(f -> f.completeExceptionally(new IOException("浏览器已关闭"))); return null;
        }
        @Override public void close() throws Exception {
            if (socket != null) socket.abort();
            if (client != null) client.close();
            if (process != null) Processes.stop(process);
            if (profile != null && Files.exists(profile)) {
                try (var files = Files.walk(profile)) {
                    for (Path path : files.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(path);
                }
            }
            socket = null; client = null; process = null; profile = null;
        }
    }

    static final class BrowserUnavailable extends IOException { BrowserUnavailable(String message) { super(message); } }
}
