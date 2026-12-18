package io.github.guantw.hapsign;

import static org.junit.jupiter.api.Assertions.*;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class HttpAndDeviceTest {
    @TempDir Path temporary;

    @ParameterizedTest @ValueSource(strings = {"401", "{\"code\":4000}", "{\"ret\":{\"code\":4000}}"})
    void recognizesHttpAndBusinessTokenExpiry(String response) throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            byte[] body = response.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(response.equals("401") ? 401 : 200, body.length); exchange.getResponseBody().write(body); exchange.close();
        }); server.start();
        AppPaths paths = Fixtures.paths(temporary);
        try (Diagnostics log = new Diagnostics(paths, false); Http http = new Http(new Cancellation(), log)) {
            assertThrows(Http.TokenExpired.class, () -> http.json("GET", "http://127.0.0.1:" + server.getAddress().getPort(), Map.of(), null, ""));
        } finally { server.stop(0); }
    }

    @Test void cancelsInFlightHttpRequest() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0); CompletableFuture<Void> entered = new CompletableFuture<>();
        server.createContext("/", exchange -> { entered.complete(null); }); server.start();
        Cancellation cancellation = new Cancellation(); AppPaths paths = Fixtures.paths(temporary);
        try (Diagnostics log = new Diagnostics(paths, false); Http http = new Http(cancellation, log)) {
            var outcome = new CompletableFuture<Throwable>();
            Thread.ofVirtual().start(() -> {
                try { http.text("GET", "http://127.0.0.1:" + server.getAddress().getPort(), Map.of(), null, ""); outcome.complete(null); }
                catch (Throwable e) { outcome.complete(e); }
            });
            entered.get(3, TimeUnit.SECONDS); cancellation.cancel(); assertInstanceOf(Cancellation.Cancelled.class, outcome.get(3, TimeUnit.SECONDS));
        } finally { server.stop(0); }
    }

    @Test void parsesPhysicalAndEmulatorTargetsAndFiltersConnections() throws Exception {
        var result = Installer.parseTargets("[Empty]\nDEVICE USB Connected host name\n127.0.0.1:1234 TCP Connected emulator\nOFFLINE USB Offline host", false);
        assertEquals(3, result.size()); assertTrue(result.getFirst().get("physical_candidate").getAsBoolean());
        assertTrue(result.get(1).get("likely_emulator").getAsBoolean()); assertEquals(2, Installer.parseTargets("A USB Connected h\nB TCP Connected h\nC USB Offline h", true).size());
        assertEquals("DEVICE", AgentChecks.physicalSerial(result));
        assertThrows(AgentChecks.Stop.class, () -> AgentChecks.physicalSerial(result.subList(1, 3)));
        assertThrows(AgentChecks.Stop.class, () -> AgentChecks.physicalSerial(Installer.parseTargets("A USB Connected\nB USB Connected", true)));
    }

    @ParameterizedTest @ValueSource(strings = {"[Fail] install bundle successfully", "INSTALL_FAILED_PERMISSION", "error: install bundle successfully", "nothing happened"})
    void requiresExplicitInstallSuccessWithoutFailureMarkers(String output) {
        assertThrows(java.io.IOException.class, () -> Installer.verifyInstall(new Processes.Result(0, output)));
    }

    @Test void acceptsSuccessWithErrorWordInFilename() throws Exception {
        Installer.verifyInstall(new Processes.Result(0, "install /data/local/tmp/error.hap\ninstall bundle successfully"));
        assertThrows(java.io.IOException.class, () -> Installer.verifyInstall(new Processes.Result(1, "install bundle successfully")));
    }

    @Test void distinguishesCachedGrantFromOmittedAclRequest() throws Exception {
        String name = "ohos.permission.READ_WRITE_USB_DEV";
        Path definitions = temporary.resolve("PermissionDefinitions.json");
        Json.write(definitions, Json.object("definePermissions", List.of(Json.object("name", name, "availableLevel", "normal"))));
        var permissions = HapPermissions.read(Fixtures.hap(temporary.resolve("app.hap"), false), definitions);
        var failure = assertThrows(java.io.IOException.class, () -> Installer.verifyInstall(new Processes.Result(0,
                "[Fail] install failed due to grant request permissions failed.\nPermissionName: " + name)));
        var cached = Json.object("message", failure.getMessage());
        AgentChecks.addPermissionEvidence(cached, permissions, permissions.check("normal", Set.of(name)), null, false);
        assertEquals(name, Json.string(cached, "permission"));
        assertTrue(cached.get("granted_in_profile").getAsBoolean());
        assertTrue(cached.get("requested_from_service").isJsonNull());

        var issued = Json.object("message", failure.getMessage());
        AgentChecks.addPermissionEvidence(issued, permissions, permissions.check("normal", Set.of()), Set.of(), false);
        assertFalse(issued.get("requested_from_service").getAsBoolean());
        assertFalse(issued.get("granted_in_profile").getAsBoolean());
    }
}
