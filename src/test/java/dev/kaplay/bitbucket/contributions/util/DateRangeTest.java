package dev.kaplay.bitbucket.contributions.util;

import org.junit.jupiter.api.Test;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class DateRangeTest {

    private static final ZoneId ISTANBUL = ZoneId.of("Europe/Istanbul");

    @Test
    void lateUtcEveningIsTheNextDayInIstanbul() {
        long time = Instant.parse("2026-12-02T23:30:00Z").toEpochMilli();
        assertEquals(LocalDate.of(2026, 12, 3), DateRange.toDay(time, ISTANBUL));
        assertEquals(LocalDate.of(2026, 12, 2), DateRange.toDay(time, ZoneId.of("UTC")));
    }

    @Test
    void boundariesMatchLocalMidnight() {
        DateRange day = new DateRange(LocalDate.of(2026, 12, 3), LocalDate.of(2026, 12, 3));
        assertEquals(Instant.parse("2026-12-02T21:00:00Z").toEpochMilli(), day.startMillis(ISTANBUL));
        assertEquals(Instant.parse("2026-12-03T21:00:00Z").toEpochMilli(), day.endMillis(ISTANBUL));
    }

    @Test
    void defaultsToFiftyThreeWeeksFromMonday() {
        DateRange range = DateRange.parse(null, "", LocalDate.of(2026, 12, 25));
        assertEquals(LocalDate.of(2025, 12, 22), range.from());
        assertEquals(DayOfWeek.MONDAY, range.from().getDayOfWeek());
        assertEquals(LocalDate.of(2026, 12, 25), range.to());
    }

    @Test
    void rejectsInvalidInput() {
        LocalDate today = LocalDate.of(2026, 12, 25);
        assertThrows(IllegalArgumentException.class, () -> DateRange.parse("25.12.2026", null, today));
        assertThrows(IllegalArgumentException.class, () -> DateRange.parse("2026-12-26", "2026-12-25", today));
        assertThrows(IllegalArgumentException.class, () -> DateRange.parse("2020-01-01", null, today));
    }
}
