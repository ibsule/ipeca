package org.ibs.policytransactions.application;

import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;

/**
 * Resolves the effective business date for a caller. The demo profile persists
 * a separate date per identity while ordinary processing uses the Lagos calendar.
 * Acceptance and journal timestamps continue to use the real clock.
 */
@Service
public class BusinessCalendar {

    private final JdbcClient jdbc;
    private final Clock clock;
    private final boolean demo;

    public BusinessCalendar(JdbcClient jdbc, Clock clock, Environment environment) {
        this.jdbc = jdbc;
        this.clock = clock;
        this.demo = environment.matchesProfiles("demo");
    }

    /** Returns the saved demo date, falling back to the configured clock for a new caller. */
    public LocalDate today(PolicyActor actor) {
        LocalDate current = clock.instant().atZone(ZoneId.of("Africa/Lagos")).toLocalDate();
        if (!demo) {
            return current;
        }
        return jdbc.sql("""
                SELECT business_date FROM policy_transactions.demo_business_dates
                WHERE actor_issuer = :issuer AND actor_subject = :subject
                """)
                .param("issuer", actor.issuer()).param("subject", actor.subject())
                .query(LocalDate.class).optional().orElse(current);
    }

    /** Changes only this identity's demo calendar and retains it across application restarts. */
    @Transactional
    public void setDemoDate(PolicyActor actor, LocalDate date) {
        if (!demo || date == null || date.getYear() < 1 || date.getYear() > 9998) {
            throw new IllegalArgumentException("A demo date between 1 and 9998 is required");
        }
        jdbc.sql("""
                INSERT INTO policy_transactions.demo_business_dates (actor_issuer, actor_subject, business_date)
                VALUES (:issuer, :subject, :date)
                ON CONFLICT (actor_issuer, actor_subject) DO UPDATE SET business_date = EXCLUDED.business_date
                """)
                .param("issuer", actor.issuer()).param("subject", actor.subject()).param("date", date).update();
    }
}
