package io.github.guantw.hapsign;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

final class Processes {
    record Result(int code, String output) {
        String requireSuccess(String operation) throws IOException {
            if (code != 0) throw new IOException(operation + " 失败 (code=" + code + "): " + output.strip());
            return output;
        }
    }

    static Result run(List<String> command, Duration timeout, Cancellation cancellation) throws Exception {
        cancellation.check();
        Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
        CompletableFuture<byte[]> output = new CompletableFuture<>();
        Thread reader = Thread.ofVirtual().start(() -> {
            try (var input = process.getInputStream()) { output.complete(input.readAllBytes()); }
            catch (IOException e) { output.completeExceptionally(e); }
        });
        long deadline = System.nanoTime() + timeout.toNanos();
        try {
            while (!process.waitFor(100, TimeUnit.MILLISECONDS)) {
                cancellation.check();
                if (System.nanoTime() >= deadline) throw new java.util.concurrent.TimeoutException("命令执行超时: " + command.getFirst());
            }
            cancellation.check();
            return new Result(process.exitValue(), new String(output.get(5, TimeUnit.SECONDS), StandardCharsets.UTF_8));
        } finally {
            if (process.isAlive()) stop(process);
            process.getInputStream().close();
            reader.join(1000);
        }
    }

    static void stop(Process process) throws InterruptedException {
        List<ProcessHandle> children = process.descendants().toList();
        children.reversed().forEach(ProcessHandle::destroy);
        process.destroy();
        if (!process.waitFor(1500, TimeUnit.MILLISECONDS)) process.destroyForcibly();
        children.stream().filter(ProcessHandle::isAlive).forEach(ProcessHandle::destroyForcibly);
        process.waitFor(1500, TimeUnit.MILLISECONDS);
    }
}
