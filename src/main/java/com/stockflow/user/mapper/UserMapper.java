package com.stockflow.user.mapper;

import com.stockflow.user.dto.UserResponse;
import com.stockflow.user.entity.User;

public final class UserMapper {

    private UserMapper() {
    }

    public static UserResponse toResponse(User user) {

        return new UserResponse(
                user.getId(),
                user.getName(),
                user.getEmail(),
                user.isEnabled(),
                user.getCreatedAt()
        );
    }
}