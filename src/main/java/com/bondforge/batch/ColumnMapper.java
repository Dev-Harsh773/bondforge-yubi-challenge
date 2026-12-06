package com.bondforge.batch;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.Set;

/**
 * Maps raw CSV headers (case-insensitive, ignoring underscores/spaces/dashes) to canonical field names
 * using {@code config/column_aliases.properties} and optional user {@code --mapping} overrides.
 */
public final class ColumnMapper {

    public static final Set<String> REQUIRED_COLUMNS = Set.of(
            "bond_id", "issue_date", "maturity_date", "coupon_rate_pct"
    );

    private static final Path DEFAULT_ALIASES_PATH = Path.of("config", "column_aliases.properties");

    private final Map<String, String> aliases;
    private final Map<String, String> defaults;

    public ColumnMapper(Map<String, String> aliases, Map<String, String> defaults) {
        this.aliases = Map.copyOf(aliases);
        this.defaults = Map.copyOf(defaults);
    }

    public static ColumnMapper loadDefault(Path overrideMappingFile) throws IOException {
        Map<String, String> aliasMap = new HashMap<>();
        Map<String, String> defaultMap = new HashMap<>();

        if (Files.isRegularFile(DEFAULT_ALIASES_PATH)) {
            loadPropertiesInto(DEFAULT_ALIASES_PATH, aliasMap, defaultMap);
        }
        if (overrideMappingFile != null) {
            if (!Files.isReadable(overrideMappingFile)) {
                throw new FileValidationException("UNREADABLE_FILE",
                        "Mapping file is unreadable: " + overrideMappingFile);
            }
            loadPropertiesInto(overrideMappingFile, aliasMap, defaultMap);
        }
        return new ColumnMapper(aliasMap, defaultMap);
    }

    private static void loadPropertiesInto(
            Path path, Map<String, String> aliasMap, Map<String, String> defaultMap) throws IOException {
        Properties props = new Properties();
        try (InputStream in = Files.newInputStream(path)) {
            props.load(in);
        }
        for (String key : props.stringPropertyNames()) {
            String val = props.getProperty(key).trim();
            if (key.startsWith("default.")) {
                defaultMap.put(key.substring("default.".length()).trim().toLowerCase(Locale.ROOT), val);
            } else {
                aliasMap.put(normalizeHeader(key), val.toLowerCase(Locale.ROOT));
            }
        }
    }

    /**
     * Maps raw CSV header names to canonical names, validating for duplicates and missing required columns.
     *
     * @return list of canonical header names aligned by column index
     */
    public List<String> mapHeaders(List<String> rawHeaders) {
        if (rawHeaders == null || rawHeaders.isEmpty()) {
            throw new FileValidationException("EMPTY_FILE", "CSV file has no header row");
        }
        List<String> canonical = new ArrayList<>(rawHeaders.size());
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < rawHeaders.size(); i++) {
            String raw = rawHeaders.get(i);
            if (i == 0 && raw != null && raw.startsWith("\uFEFF")) {
                raw = raw.substring(1);
            }
            String norm = normalizeHeader(raw);
            if (norm.isEmpty()) {
                throw new FileValidationException("INVALID_HEADER", "Empty column header at index " + i);
            }
            String mapped = aliases.getOrDefault(norm, raw.trim().toLowerCase(Locale.ROOT).replace(' ', '_'));
            if (!seen.add(mapped)) {
                throw new FileValidationException("DUPLICATE_HEADER",
                        "Duplicate column header mapping to '" + mapped + "' (raw: '" + raw + "')");
            }
            canonical.add(mapped);
        }

        List<String> missing = new ArrayList<>();
        for (String req : REQUIRED_COLUMNS) {
            if (!seen.contains(req)) {
                missing.add(req);
            }
        }
        if (!missing.isEmpty()) {
            throw new FileValidationException("MISSING_REQUIRED_COLUMNS",
                    "Missing required column(s): " + String.join(", ", missing));
        }
        return canonical;
    }

    public Map<String, String> defaults() {
        return defaults;
    }

    public static String normalizeHeader(String raw) {
        if (raw == null) {
            return "";
        }
        return raw.trim()
                .toLowerCase(Locale.ROOT)
                .replace("_", "")
                .replace(" ", "")
                .replace("-", "");
    }
}
