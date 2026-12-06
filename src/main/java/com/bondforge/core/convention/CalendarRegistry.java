package com.bondforge.core.convention;

import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Registry of holiday calendars keyed by normalized uppercase name.
 * Loads built-in WEEKENDS plus CSV files discovered in {@code data/calendars}.
 */
public final class CalendarRegistry {

    private static final Path DEFAULT_CALENDAR_DIR = Path.of("data", "calendars");
    private static final CalendarRegistry DEFAULT_INSTANCE = createDefault();

    private final Map<String, HolidayCalendar> calendars = new ConcurrentHashMap<>();

    public CalendarRegistry() {
        register(WeekendsCalendar.INSTANCE);
    }

    private static CalendarRegistry createDefault() {
        CalendarRegistry registry = new CalendarRegistry();
        if (Files.isDirectory(DEFAULT_CALENDAR_DIR)) {
            try {
                registry.loadDirectory(DEFAULT_CALENDAR_DIR);
            } catch (IOException ex) {
                throw new IllegalStateException("Failed to load default calendars from " + DEFAULT_CALENDAR_DIR, ex);
            }
        }
        return registry;
    }

    public static CalendarRegistry defaultRegistry() {
        return DEFAULT_INSTANCE;
    }

    /**
     * Registers a calendar under its canonical name and optional aliases.
     */
    public void register(HolidayCalendar calendar, String... aliases) {
        Objects.requireNonNull(calendar, "calendar");
        calendars.put(normalize(calendar.name()), calendar);
        for (String alias : aliases) {
            if (alias != null && !alias.isBlank()) {
                calendars.put(normalize(alias), calendar);
            }
        }
    }

    /**
     * Loads all {@code *.csv} files in {@code directory}; filename stem becomes the calendar name.
     */
    public void loadDirectory(Path directory) throws IOException {
        Objects.requireNonNull(directory, "directory");
        if (!Files.isDirectory(directory)) {
            throw new IllegalArgumentException("Calendar directory does not exist: " + directory);
        }
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(directory, "*.csv")) {
            for (Path csv : stream) {
                String filename = csv.getFileName().toString();
                String stem = filename.substring(0, filename.length() - 4);
                if ("WEEKENDS".equalsIgnoreCase(stem)) {
                    continue;
                }
                register(CsvHolidayCalendar.fromCsv(stem.toUpperCase(Locale.ROOT), csv));
            }
        }
    }

    /**
     * Looks up a registered calendar by name (case-insensitive).
     */
    public HolidayCalendar get(String name) {
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("Calendar name cannot be blank");
        }
        HolidayCalendar cal = calendars.get(normalize(name));
        if (cal == null) {
            throw new IllegalArgumentException("Unknown calendar: " + name);
        }
        return cal;
    }

    public boolean contains(String name) {
        return name != null && !name.isBlank() && calendars.containsKey(normalize(name));
    }

    public Set<String> registeredNames() {
        Map<String, String> canonical = new LinkedHashMap<>();
        calendars.values().forEach(c -> canonical.put(c.name(), c.name()));
        return Collections.unmodifiableSet(canonical.keySet());
    }

    private static String normalize(String raw) {
        return raw.trim().toUpperCase(Locale.ROOT).replace('-', '_').replace(' ', '_');
    }
}
