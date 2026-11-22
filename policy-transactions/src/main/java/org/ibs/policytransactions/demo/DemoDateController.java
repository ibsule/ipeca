package org.ibs.policytransactions.demo;

import org.springframework.context.annotation.Profile;
import org.ibs.policytransactions.application.BusinessCalendar;
import org.ibs.policytransactions.application.PolicyActor;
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

    private final BusinessCalendar calendar;

    DemoDateController(BusinessCalendar calendar) {
        this.calendar = calendar;
    }

    /** Lets the workbench display the effective date accepted by the local demo. */
    @GetMapping("/demo/business-date")
    BusinessDate date(@AuthenticationPrincipal Jwt actor) {
        return new BusinessDate(calendar.today(identity(actor)));
    }

    @PutMapping("/demo/business-date")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void changeDate(@AuthenticationPrincipal Jwt actor, @RequestBody BusinessDate request) {
        if (request.date() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "date is required");
        }
        try {
            calendar.setDemoDate(identity(actor), request.date());
        } catch (IllegalArgumentException exception) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, exception.getMessage());
        }
    }

    private static PolicyActor identity(Jwt actor) {
        return new PolicyActor(actor.getClaimAsString("iss"), actor.getSubject());
    }

    /** The new business date in the Lagos calendar. */
    record BusinessDate(LocalDate date) {
    }
}
