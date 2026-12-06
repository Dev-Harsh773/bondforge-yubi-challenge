package com.bondforge.core.convention;

import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVRecord;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.HashSet;
import java.util.Objects;
import java.util.Set;

/**
 * Holiday calendar backed by an immutable set of ISO dates loaded from CSV.
 */
public final class CsvHolidayCalendar implements HolidayCalendar {

    private static final CSVFormat CSV_FORMAT = CSVFormat.DEFAULT.builder()
            .setHeader()
            .setSkipHeaderRecord(true)
            .setIgnoreEmptyLines(true)
            .setTrim(true)
            .setCommentMarker('#')
            .build();

    private final String name;
    private final Set<LocalDate> holidays;

    public CsvHolidayCalendar(String name, Set<LocalDate> holidays) {
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("Calendar name cannot be blank");
        }
        this.name = name.trim();
        this.holidays = Set.copyOf(Objects.requireNonNull(holidays, "holidays"));
    }

    /**
     * Loads a holiday calendar from a CSV file with a {@code date} column (ISO yyyy-MM-dd).
     */
    public static CsvHolidayCalendar fromCsv(String name, Path csvPath) throws IOException {
        Objects.requireNonNull(csvPath, "csvPath");
        try (Reader reader = Files.newBufferedReader(csvPath, StandardCharsets.UTF_8)) {
            return fromCsv(name, reader);
        }
    }

    /**
     * Loads a holiday calendar from a CSV reader with a {@code date} column (ISO yyyy-MM-dd).
     */
    public static CsvHolidayCalendar fromCsv(String name, Reader reader) throws IOException {
        Objects.requireNonNull(reader, "reader");
        Set<LocalDate> dates = new HashSet<>();
        try (CSVParser parser = CSV_FORMAT.parse(reader)) {
            if (!parser.getHeaderMap().containsKey("date")) {
                throw new IllegalArgumentException("Holiday CSV for '" + name + "' must contain a 'date' column");
            }
            for (CSVRecord record : parser) {
                String rawDate = record.get("date");
                if (rawDate == null || rawDate.isBlank()) {
                    continue;
                }
                try {
                    dates.add(LocalDate.parse(rawDate.trim()));
                } catch (DateTimeParseException ex) {
                    throw new IllegalArgumentException(
                            "Invalid ISO date '" + rawDate + "' in calendar '" + name + "' at row " + record.getRecordNumber(),
                            ex);
                }
            }
        }
        return new CsvHolidayCalendar(name, dates);
    }

    @Override
    public String name() {
        return name;
    }

    @Override
    public boolean isHoliday(LocalDate date) {
        Objects.requireNonNull(date, "date");
        return holidays.contains(date);
    }

    public Set<LocalDate> holidays() {
        return holidays;
    }
}
