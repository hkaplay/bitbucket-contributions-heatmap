package dev.kaplay.bitbucket.contributions.util;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.time.temporal.TemporalAdjusters;

/** A range of local days, inclusive at both ends, and day &lt;-&gt; timestamp conversions. */
public record DateRange(LocalDate from, LocalDate to) {

    static final int WEEKS = 53;
    static final int MAX_DAYS = 800;

    public DateRange {
        if (from.isAfter(to)) {
            throw new IllegalArgumentException("from > to");
        }
        if (ChronoUnit.DAYS.between(from, to) > MAX_DAYS) {
            throw new IllegalArgumentException("range > " + MAX_DAYS + " days");
        }
    }

    /** Fills in missing ends with the default: 53 weeks ending today, aligned to Monday. */
    public static DateRange parse(String from, String to, LocalDate today) {
        LocalDate end = blank(to) ? today : day(to);
        LocalDate start = blank(from)
                ? end.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).minusWeeks(WEEKS - 1L)
                : day(from);
        return new DateRange(start, end);
    }

    public static LocalDate day(String value) {
        try {
            return LocalDate.parse(value);
        } catch (DateTimeParseException e) {
            throw new IllegalArgumentException("invalid date, expected yyyy-MM-dd");
        }
    }

    public static LocalDate toDay(long epochMillis, ZoneId zone) {
        return Instant.ofEpochMilli(epochMillis).atZone(zone).toLocalDate();
    }

    /** First instant of the range (inclusive). */
    public long startMillis(ZoneId zone) {
        return from.atStartOfDay(zone).toInstant().toEpochMilli();
    }

    /** End of the range (exclusive). */
    public long endMillis(ZoneId zone) {
        return to.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli();
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }
}
