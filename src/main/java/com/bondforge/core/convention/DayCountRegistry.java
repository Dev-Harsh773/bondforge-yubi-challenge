package com.bondforge.core.convention;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Registry of day-count conventions keyed by normalized uppercase name and aliases.
 */
public final class DayCountRegistry {

    private static final DayCountRegistry DEFAULT_INSTANCE = createDefault();

    private final Map<String, DayCount> registry = new ConcurrentHashMap<>();
    private final Map<String, DayCount> canonicalOrder = Collections.synchronizedMap(new LinkedHashMap<>());

    public DayCountRegistry() {
    }

    private static DayCountRegistry createDefault() {
        DayCountRegistry r = new DayCountRegistry();
        r.register(new Thirty360UsDayCount(), "30/360", "30/360 USA", "30U/360", "THIRTY360_US");
        r.register(new Thirty360EuroDayCount(), "30/360 E", "30/360 EURO", "EUROBONDBASIS", "30E360");
        r.register(new Act360DayCount(), "ACTUAL/360", "A/360", "ACT360");
        r.register(new Act365FixedDayCount(), "ACT/365", "ACTUAL/365F", "ACTUAL/365 (FIXED)", "ACTUAL/365", "A/365F", "ACT365F");
        r.register(new ActActIsdaDayCount(), "ACTUAL/ACTUAL ISDA", "ACT/ACT", "ACTUAL/ACTUAL", "ISDA");
        r.register(new ActActIcmaDayCount(), "ACTUAL/ACTUAL ICMA", "ACT/ACT ISMA", "ACTUAL/ACTUAL ISMA", "ICMA", "ISMA");
        return r;
    }

    public static DayCountRegistry defaultRegistry() {
        return DEFAULT_INSTANCE;
    }

    /**
     * Registers a day-count implementation under its canonical name and any aliases.
     */
    public void register(DayCount dayCount, String... aliases) {
        Objects.requireNonNull(dayCount, "dayCount");
        canonicalOrder.put(dayCount.name(), dayCount);
        registry.put(normalize(dayCount.name()), dayCount);
        for (String alias : aliases) {
            if (alias != null && !alias.isBlank()) {
                registry.put(normalize(alias), dayCount);
            }
        }
    }

    /**
     * Resolves a day-count convention by canonical name or alias (case-insensitive).
     */
    public DayCount get(String name) {
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("Day-count name cannot be blank");
        }
        DayCount dc = registry.get(normalize(name));
        if (dc == null) {
            throw new IllegalArgumentException("Unsupported day count: " + name);
        }
        return dc;
    }

    public boolean contains(String name) {
        return name != null && !name.isBlank() && registry.containsKey(normalize(name));
    }

    public Set<String> supportedNames() {
        synchronized (canonicalOrder) {
            return Set.copyOf(canonicalOrder.keySet());
        }
    }

    private static String normalize(String raw) {
        return raw.trim().toUpperCase(Locale.ROOT).replace('_', ' ').replaceAll("\\s+", " ");
    }
}
