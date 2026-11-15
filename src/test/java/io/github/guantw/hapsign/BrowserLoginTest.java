package io.github.guantw.hapsign;

import static org.junit.jupiter.api.Assertions.*;
import com.google.gson.JsonObject;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class BrowserLoginTest {
    @TempDir Path temporary;

    @Test
    @org.junit.jupiter.api.condition.EnabledIfSystemProperty(named = "hapsign.browserSmoke", matches = "true")
    void controlsInstalledBrowserWithTemporaryProfile() throws Exception {
        AppPaths paths = Fixtures.paths(temporary);
        try (Diagnostics log = new Diagnostics(paths, false)) {
            BrowserLogin login = new BrowserLogin(paths, log, new Cancellation(), null);
            try (var browser = login.new ManagedBrowser("system_controlled")) {
                JsonObject version = browser.command("Browser.getVersion", Json.object());
                assertFalse(Json.string(version.getAsJsonObject("result"), "product").isEmpty());
                browser.navigate("data:text/plain,HapSign%20browser%20check");
                JsonObject targets = browser.command("Target.getTargets", Json.object());
                assertTrue(targets.getAsJsonObject("result").getAsJsonArray("targetInfos").asList().stream()
                        .anyMatch(value -> Json.string(value.getAsJsonObject(), "url").contains("HapSign%20browser%20check")));
            }
        }
    }

    @ParameterizedTest @ValueSource(strings = {"form", "json", "multipart", "missingType"})
    void callbackAcceptsExistingEncodingsAndBodyOverridesQuery(String format) throws Exception {
        CompletableFuture<String> result = new CompletableFuture<>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> BrowserLogin.callback(exchange, "expected", result)); server.start();
        try (HttpClient client = HttpClient.newHttpClient()) {
            String body = "code=expected&tempToken=test-token", type = "application/x-www-form-urlencoded";
            if (format.equals("json")) { body = "{\"data\":{\"code\":\"expected\",\"tempToken\":\"test-token\"}}"; type = "application/json"; }
            if (format.equals("multipart") || format.equals("missingType")) {
                body = "--boundary\r\nContent-Disposition: form-data; name=\"code\"\r\n\r\nexpected\r\n--boundary\r\nContent-Disposition: form-data; name=\"tempToken\"\r\n\r\ntest-token\r\n--boundary--\r\n";
                type = format.equals("missingType") ? "text/plain" : "multipart/form-data; boundary=boundary";
            }
            var response = client.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/?code=wrong"))
                    .header("Content-Type", type).POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
            assertEquals(302, response.statusCode()); assertEquals("test-token", result.get(2, TimeUnit.SECONDS));
            assertFalse(response.body().contains("test-token"));
        } finally { server.stop(0); }
    }

    @Test void wrongCsrfAndPreflightDoNotCompleteLoginButDenialDoes() throws Exception {
        CompletableFuture<String> result = new CompletableFuture<>(); HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> BrowserLogin.callback(exchange, "expected", result)); server.start();
        try (HttpClient client = HttpClient.newHttpClient()) {
            String base = "http://127.0.0.1:" + server.getAddress().getPort();
            var preflight = client.send(HttpRequest.newBuilder(URI.create(base)).header("Origin", Config.BASE_URL).header("Access-Control-Request-Private-Network", "true")
                    .method("OPTIONS", HttpRequest.BodyPublishers.noBody()).build(), HttpResponse.BodyHandlers.ofString());
            assertEquals(204, preflight.statusCode()); assertEquals("true", preflight.headers().firstValue("Access-Control-Allow-Private-Network").orElseThrow());
            assertEquals(Config.BASE_URL, preflight.headers().firstValue("Access-Control-Allow-Origin").orElseThrow()); assertFalse(result.isDone());
            var invalid = client.send(HttpRequest.newBuilder(URI.create(base + "/?code=wrong&tempToken=secret")).build(), HttpResponse.BodyHandlers.ofString());
            assertEquals(400, invalid.statusCode()); assertFalse(result.isDone());
            var denied = client.send(HttpRequest.newBuilder(URI.create(base + "/?code=expected&quit=access_denied")).build(), HttpResponse.BodyHandlers.ofString());
            assertEquals(400, denied.statusCode()); assertTrue(result.isCompletedExceptionally());
        } finally { server.stop(0); }
    }

    @Test void externalHandoffReturnsTokenAndClosesPort() throws Exception {
        Cancellation cancellation = new Cancellation(); CompletableFuture<JsonObject> event = new CompletableFuture<>();
        CompletableFuture<String> result = new CompletableFuture<>(); AppPaths paths = Fixtures.paths(temporary);
        try (Diagnostics log = new Diagnostics(paths, false); HttpClient client = HttpClient.newHttpClient()) {
            Thread thread = Thread.ofVirtual().start(() -> {
                try { result.complete(new BrowserLogin(paths, log, cancellation, event::complete).login("external", 0, 10)); }
                catch (Exception e) { result.completeExceptionally(e); }
            });
            JsonObject handoff = event.get(5, TimeUnit.SECONDS); String address = Json.string(handoff, "verification_uri");
            Map<String, String> query = BrowserLogin.query(URI.create(address).getRawQuery()); int port = Integer.parseInt(query.get("port"));
            assertEquals("127.0.0.1", Json.string(handoff, "callback_host"));
            client.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/?" + Http.form(Map.of("code", query.get("code"), "tempToken", "test-token")))).build(), HttpResponse.BodyHandlers.discarding());
            assertEquals("test-token", result.get(5, TimeUnit.SECONDS)); thread.join(1000);
            try (var socket = new java.net.ServerSocket()) { socket.bind(new InetSocketAddress("127.0.0.1", port)); }
        } finally { cancellation.cancel(); }
    }

    @Test void cancelReleasesCallbackPortWithoutBrowserOrAccount() throws Exception {
        Cancellation cancellation = new Cancellation(); CompletableFuture<JsonObject> event = new CompletableFuture<>(); CompletableFuture<Throwable> result = new CompletableFuture<>();
        AppPaths paths = Fixtures.paths(temporary);
        try (Diagnostics log = new Diagnostics(paths, false)) {
            Thread.ofVirtual().start(() -> {
                try { new BrowserLogin(paths, log, cancellation, event::complete).login("external", 0, 30); result.complete(null); }
                catch (Throwable e) { result.complete(e); }
            });
            int port = event.get(5, TimeUnit.SECONDS).get("callback_port").getAsInt(); cancellation.cancel();
            assertInstanceOf(Cancellation.Cancelled.class, result.get(5, TimeUnit.SECONDS));
            try (var socket = new java.net.ServerSocket()) { socket.bind(new InetSocketAddress("127.0.0.1", port)); }
        } finally { cancellation.cancel(); }
    }
}
