package com.stockflow.auth.dto;

import jakarta.validation.Validation;
import jakarta.validation.ValidatorFactory;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class RegisterRequestTest {

    @Test
    void shouldAcceptValidRegistrationRequest() {

        try (ValidatorFactory factory =
                     Validation.buildDefaultValidatorFactory()) {

            RegisterRequest request = new RegisterRequest(
                    "Pranav",
                    "PRANAV@example.com",
                    "example-only-passphrase"
            );

            var violations = factory
                    .getValidator()
                    .validate(request);

            assertTrue(violations.isEmpty());

            assertEquals(
                    "pranav@example.com",
                    request.email()
            );
        }
    }

    @Test
    void shouldRejectInvalidRegistrationRequest() {

        try (ValidatorFactory factory =
                     Validation.buildDefaultValidatorFactory()) {

            RegisterRequest request = new RegisterRequest(
                    "",
                    "invalid-email",
                    "123"
            );

            var violations = factory
                    .getValidator()
                    .validate(request);

            assertEquals(3, violations.size());
        }
    }
}