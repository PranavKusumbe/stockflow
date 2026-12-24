package com.stockflow.auth.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.*;


import java.util.Locale;

public record RegisterRequest(

        @NotBlank(message = "Name is required")
        @Size(max = 100, message = "Name is too long")
        String name,

        @NotBlank(message = "Email is required")
        @Email(message = "Invalid email address")
        @Size(max = 255, message = "Email is too long")
        String email,

        @NotNull(message = "Password is required")
        @Size(min = 15, max = 128,
                message = "Password must be between 15 and 128 characters")
        @JsonProperty(access = JsonProperty.Access.WRITE_ONLY)
        String password

) {

    public RegisterRequest {

        if (name != null) {
            name = name.strip();
        }

        if (email != null) {
            email = email.strip().toLowerCase(Locale.ROOT);
        }
    }

    @Override
    public String toString() {
        return "RegisterRequest[REDACTED]";
    }
}