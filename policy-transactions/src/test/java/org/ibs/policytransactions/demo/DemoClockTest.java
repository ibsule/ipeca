package org.ibs.policytransactions.demo;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;

import static org.junit.jupiter.api.Assertions.assertEquals;

class DemoClockTest {

    @Test
    void zonedViewsShareBusinessDateChanges() {
        DemoClock clock = new DemoClock();
        var utc = clock.withZone(ZoneOffset.UTC);
        assertEquals(LocalDate.of(2027, 1, 1), LocalDate.now(clock));

        clock.businessDate(LocalDate.of(2027, 7, 20));

        assertEquals(ZoneId.of("Africa/Lagos"), clock.getZone());
        assertEquals(ZoneOffset.UTC, utc.getZone());
        assertEquals(clock.instant(), utc.instant());
        assertEquals(LocalDate.of(2027, 7, 20), LocalDate.now(clock));
        assertEquals(LocalDate.of(2027, 7, 19), LocalDate.now(utc));
    }
}
