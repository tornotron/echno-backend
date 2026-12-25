package org.tornotron.echno_backend.common.time;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;
import java.time.ZoneId;

/**
 * The application's idea of what day it is at the sites.
 *
 * <p>Journal entry dates, leave dates, holiday years, document expiry and fiscal years are site
 * dates, so "today" is read in the sites' zone, {@value #DEFAULT_ZONE} unless
 * {@value #ZONE_PROPERTY} says otherwise. The JVM runs in UTC (pinned in the image and the test
 * tasks), so {@code LocalDate.now()} gave yesterday's date between 00:00 and 05:30 IST, and an
 * entry or a leave request dated today was refused as future-dated (#1109).
 *
 * <p>Audit timestamps ({@code createdAt}, {@code approvedAt} and the like) stay on the JVM's UTC
 * clock; only the site calendar date comes from here.
 *
 * <p>The clock is not a default candidate, so it is injected only where {@link SiteClock} asks for
 * it and never into an unqualified {@code Clock} elsewhere.
 */
@Configuration(proxyBeanMethods = false)
public class SiteClockConfiguration {

    public static final String ZONE_PROPERTY = "echno.site.zone";
    public static final String DEFAULT_ZONE = "Asia/Kolkata";

    /**
     * The system clock in the default site zone, for code built outside the Spring context (a
     * mapper made with {@code Mappers.getMapper}, a service made with {@code new} in a test).
     * Inside the context the {@link SiteClock} bean replaces it.
     */
    public static Clock defaultClock() {
        return Clock.system(ZoneId.of(DEFAULT_ZONE));
    }

    @Bean(defaultCandidate = false)
    @SiteClock
    public Clock siteClock(@Value("${" + ZONE_PROPERTY + ":" + DEFAULT_ZONE + "}") String zone) {
        return Clock.system(ZoneId.of(zone));
    }
}
