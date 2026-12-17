package io.github.guantw.hapsign;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import java.util.logging.FileHandler;
import java.util.logging.Formatter;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.regex.Pattern;

final class Diagnostics implements AutoCloseable {
    private static final Pattern SECRET = Pattern.compile("(?i)(\\b(?:temp[_-]?token|access[_-]?token|refresh[_-]?token|jwt[_-]?token|oauth2[_-]?token|keystore[_-]?password|password|passwd|secret|token|code)\\b)(\\s*['\"]?\\s*[:=]\\s*['\"]?)([^&,\\s}'\"\\]\\)]+)");
    private static final Pattern AUTH = Pattern.compile("(?i)(\\bauthorization\\b)(\\s*['\"]?\\s*[:=]\\s*['\"]?)(Bearer\\s+)?([^&,\\s}'\"\\]\\)]+)");
    private static final Pattern BEARER = Pattern.compile("(?i)(\\bBearer\\s+)([^\\s,}'\"\\]\\)]+)");
    private static final Pattern UDID = Pattern.compile("(?i)(?<![0-9a-f])[0-9a-f]{64}(?![0-9a-f])");
    final CopyOnWriteArrayList<Consumer<String>> listeners = new CopyOnWriteArrayList<>();
    private final String password;
    private final boolean verbose;
    boolean quiet;
    private boolean sensitive;
    private FileHandler file;

    Diagnostics(AppPaths paths, boolean verbose) {
        this.password = paths.env("HAPSIGN_KEYSTORE_PASSWORD", "123456");
        this.verbose = verbose;
    }

    static boolean validUdid(String value) { return value != null && UDID.matcher(value.trim()).matches(); }

    static String redact(String text) {
        String value = AUTH.matcher(text).replaceAll("$1$2<redacted>");
        value = SECRET.matcher(value).replaceAll("$1$2<redacted>");
        value = BEARER.matcher(value).replaceAll("$1<redacted>");
        return UDID.matcher(value).replaceAll("<redacted-udid>");
    }

    Path configureFile(AppPaths paths, Settings settings) throws IOException {
        if (file != null) file.close();
        sensitive = settings.logSensitiveData() && settings.logLevel().equals("DEBUG");
        Path directory = paths.application.resolve("logs");
        try {
            file = createFile(directory);
        } catch (IOException e) {
            directory = paths.userData().resolve("logs");
            file = createFile(directory);
        }
        file.setLevel(switch (settings.logLevel()) {
            case "DEBUG" -> Level.FINE; case "WARNING" -> Level.WARNING; case "ERROR" -> Level.SEVERE; default -> Level.INFO;
        });
        return directory.resolve("hapsign.log");
    }

    private FileHandler createFile(Path directory) throws IOException {
        Files.createDirectories(directory);
        FileHandler handler = new FileHandler(directory.resolve("hapsign.log").toString(), 4 * 1024 * 1024, 4, true);
        handler.setEncoding("UTF-8");
        handler.setFormatter(new Formatter() {
            @Override public String format(LogRecord record) {
                return DateTimeFormatter.ISO_LOCAL_DATE_TIME.format(LocalDateTime.now()) + " " + record.getLevel() + " " + record.getMessage() + "\n";
            }
        });
        return handler;
    }

    void info(String message) { log(Level.INFO, message); }
    void warning(String message) { log(Level.WARNING, message); }
    void error(String message) { log(Level.SEVERE, message); }
    void debug(String message) { log(Level.FINE, message); }
    void sensitive(String message) { if (sensitive) log(Level.FINE, message, true); }

    private void log(Level level, String message) {
        log(level, message, false);
    }

    private void log(Level level, String message, boolean includeSensitive) {
        String safe = password.isEmpty() ? message : message.replace(password, "<redacted>");
        if (!includeSensitive) safe = redact(safe);
        if (verbose || level.intValue() >= (quiet ? Level.WARNING : Level.INFO).intValue()) System.err.println("[" + level.getName() + "] " + safe);
        if (file != null) { file.publish(new LogRecord(level, safe)); file.flush(); }
        if (level.intValue() >= Level.INFO.intValue()) for (Consumer<String> listener : listeners) listener.accept(safe);
    }

    @Override public void close() { if (file != null) file.close(); }
}
