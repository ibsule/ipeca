package org.ibs.policytransactions.application;

import org.ibs.policytransactions.domain.premium.MotorRatingRule;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

import java.math.BigDecimal;
import java.time.Clock;

/** Supplies the clock and the published rating rule for the demo motor product. */
@Configuration(proxyBeanMethods = false)
class IssuanceDefaults {

    @Bean
    @Profile("!demo")
    Clock policyClock() {
        return Clock.systemUTC();
    }

    @Bean
    MotorRatingRule motorRatingRule() {
        return new MotorRatingRule("MOTOR-V1", new BigDecimal("0.05"));
    }
}
