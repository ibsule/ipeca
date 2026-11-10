package org.ibs.policytransactions.demo;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

/** Supplies the adjustable business clock for the isolated demo profile. */
@Configuration(proxyBeanMethods = false)
@Profile("demo")
class DemoConfiguration {

    @Bean
    DemoClock policyClock() {
        return new DemoClock();
    }
}
