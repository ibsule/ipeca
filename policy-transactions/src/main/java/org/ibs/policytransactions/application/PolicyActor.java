package org.ibs.policytransactions.application;

/**
 * The authenticated identity behind a policy operation. The issuer scopes
 * the subject because different identity providers can reuse subject values.
 */
public record PolicyActor(String issuer, String subject) {

    public PolicyActor {
        if (issuer == null || issuer.isBlank() || subject == null || subject.isBlank()) {
            throw new IllegalArgumentException("A policy actor requires an issuer and subject");
        }
    }
}
