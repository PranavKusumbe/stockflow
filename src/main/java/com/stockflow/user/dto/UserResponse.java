package com.stockflow.user.dto;

import java.time.Instant;

public record UserResponse(

        Long id,
        String name,
        String email,
        boolean enabled,
        Instant createdAt

) {
}