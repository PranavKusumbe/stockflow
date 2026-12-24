package com.stockflow.user.entity;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.Locale;

@Entity
@Table(name = "users")
public class User {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 100)
    private String name;

    @Column(nullable = false, unique = true, length = 255)
    private String email;

    @Column(name = "password_hash", nullable = false, length = 255)
    private String passwordHash;

    @Column(nullable = false)
    private boolean enabled;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected User() {
    }

    public User(String name, String email, String passwordHash) {

        changeName(name);

        if (email == null || email.isBlank()) {
            throw new IllegalArgumentException("Email is required");
        }

        this.email = email.strip().toLowerCase(Locale.ROOT);

        if (this.email.length() > 255) {
            throw new IllegalArgumentException("Email is too long");
        }

        if (passwordHash == null || passwordHash.isBlank()
                || passwordHash.length() > 255) {
            throw new IllegalArgumentException("Invalid password hash");
        }

        this.passwordHash = passwordHash;
        this.enabled = true;
        this.createdAt = Instant.now();
    }

    public void changeName(String name) {

        if (name == null || name.isBlank()
                || name.strip().length() > 100) {
            throw new IllegalArgumentException("Invalid name");
        }

        this.name = name.strip();
    }

    public void disable() {
        this.enabled = false;
    }

    public void enable() {
        this.enabled = true;
    }

    public Long getId() {
        return id;
    }

    public String getName() {
        return name;
    }

    public String getEmail() {
        return email;
    }

    public String getPasswordHash() {
        return passwordHash;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}