package io.github.guantw.hapsign;

import static org.junit.jupiter.api.Assertions.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ProcessesTest {
    @TempDir Path temporary;

    static List<String> command(String... arguments) {
        var values = new java.util.ArrayList<>(List.of(Path.of(System.getProperty("java.home"), "bin", AppPaths.platformName().equals("windows") ? "java.exe" : "java").toString(),
                "-cp", System.getProperty("java.class.path"), ProcessFixture.class.getName()));
        values.addAll(List.of(arguments)); return values;
    }

    @Test void capturesUtf8AndDoesNotStartCancelledCommand() throws Exception {
        assertEquals("工具输出", Processes.run(command("output"), Duration.ofSeconds(10), new Cancellation()).output().strip());
        Cancellation cancelled = new Cancellation(); cancelled.cancel();
        assertThrows(Cancellation.Cancelled.class, () -> Processes.run(command("tree", temporary.resolve("pid").toString()), Duration.ofSeconds(10), cancelled));
        assertFalse(Files.exists(temporary.resolve("pid")));
    }

    @ParameterizedTest @ValueSource(booleans = {false, true}) void stopsWholeProcessTreeOnCancelOrTimeout(boolean timeout) throws Exception {
        Path pidFile = temporary.resolve("pids"); Cancellation cancellation = new Cancellation(); var finished = new CompletableFuture<Throwable>();
        Thread.ofVirtual().start(() -> {
            try { Processes.run(command("tree", pidFile.toString()), Duration.ofSeconds(timeout ? 3 : 30), cancellation); finished.complete(null); }
            catch (Throwable e) { finished.complete(e); }
        });
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (!Files.exists(pidFile) && !finished.isDone() && System.nanoTime() < deadline) Thread.sleep(20);
        assertTrue(Files.exists(pidFile), "fixture process must start");
        List<Long> pids = Files.readAllLines(pidFile).stream().map(Long::valueOf).toList();
        if (!timeout) cancellation.cancel();
        Throwable result = finished.get(10, TimeUnit.SECONDS);
        if (timeout) assertInstanceOf(java.util.concurrent.TimeoutException.class, result);
        else assertInstanceOf(Cancellation.Cancelled.class, result);
        deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
        while (pids.stream().anyMatch(pid -> ProcessHandle.of(pid).map(ProcessHandle::isAlive).orElse(false)) && System.nanoTime() < deadline) Thread.sleep(30);
        for (long pid : pids) assertFalse(ProcessHandle.of(pid).map(ProcessHandle::isAlive).orElse(false), "process still alive: " + pid);
    }

    public static class ProcessFixture {
        public static void main(String[] args) throws Exception {
            if (args[0].equals("output")) { System.out.write("工具输出\n".getBytes(java.nio.charset.StandardCharsets.UTF_8)); return; }
            if (args[0].equals("tree")) {
                Process child = new ProcessBuilder(command("sleep")).start();
                Files.writeString(Path.of(args[1]), ProcessHandle.current().pid() + "\n" + child.pid());
                child.waitFor();
            } else Thread.sleep(60000);
        }
    }
}
