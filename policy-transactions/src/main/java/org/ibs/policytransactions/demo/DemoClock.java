package org.ibs.policytransactions.demo;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Advances the demo's business date without changing the host clock.
 * Zoned views share the same instant so date changes stay consistent.
 */
public final class DemoClock extends Clock {

    private static final ZoneId BUSINESS_ZONE = ZoneId.of("Africa/Lagos");
    private final AtomicReference<Instant> instant;
    private final ZoneId zone;

    public DemoClock() {
        this(new AtomicReference<>(LocalDate.of(2027, 1, 1)
                .atStartOfDay(BUSINESS_ZONE).toInstant()), BUSINESS_ZONE);
    }

    private DemoClock(AtomicReference<Instant> instant, ZoneId zone) {
        this.instant = instant;
        this.zone = zone;
    }

    public void businessDate(LocalDate date) {
        instant.set(Objects.requireNonNull(date, "date").atStartOfDay(BUSINESS_ZONE).toInstant());
    }

    @Override
    public ZoneId getZone() {
        return zone;
    }

    @Override
    public Clock withZone(ZoneId zone) {
        return new DemoClock(instant, Objects.requireNonNull(zone, "zone"));
    }

    @Override
    public Instant instant() {
        return instant.get();
    }
}
