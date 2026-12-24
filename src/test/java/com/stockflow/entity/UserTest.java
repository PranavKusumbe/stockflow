package com.stockflow.entity;

import com.stockflow.user.entity.User;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class UserTest {

    @Test
    void shouldCreateEnabledUser() {

        User user = new User(
                "Pranav",
                "PRANAV@gmail.com",
                "test-only-placeholder"
        );

        assertTrue(user.isEnabled());
        assertNull(user.getId());
        assertNotNull(user.getCreatedAt());
        assertEquals("pranav@gmail.com", user.getEmail());
    }

    @Test
    void shouldDisableUser() {

        User user = new User(
                "Pranav",
                "pranav@gmail.com",
                "test-only-placeholder"
        );

        user.disable();

        assertFalse(user.isEnabled());
    }

    @Test
    void shouldRejectEmptyName() {

        assertThrows(
                IllegalArgumentException.class,
                () -> new User(
                        "",
                        "pranav@gmail.com",
                        "test-only-placeholder"
                )
        );
    }
}
