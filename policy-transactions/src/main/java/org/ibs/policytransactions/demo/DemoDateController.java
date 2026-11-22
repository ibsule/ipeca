package org.ibs.policytransactions.demo;

import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDate;

/** Exposes the local demo business date used by policy commands. */
@RestController
@Profile("demo")
class DemoDateController {

    private final DemoClock clock;

    DemoDateController(DemoClock clock) {
        this.clock = clock;
    }

    /** Lets the workbench display the effective date accepted by the local demo. */
    @GetMapping("/demo/business-date")
    BusinessDate date() {
        return new BusinessDate(LocalDate.now(clock));
    }

    @PutMapping("/demo/business-date")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void changeDate(@AuthenticationPrincipal Jwt actor, @RequestBody BusinessDate request) {
        if (request.date() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "date is required");
        }
        clock.businessDate(request.date());
    }

    /** The new business date in the Lagos calendar. */
    record BusinessDate(LocalDate date) {
    }
}
