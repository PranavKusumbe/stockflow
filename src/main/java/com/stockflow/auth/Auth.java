package com.stockflow.auth;

import com.nimbusds.jose.jwk.source.ImmutableSecret;
import com.stockflow.auth.dto.RegisterRequest;
import com.stockflow.common.exception.ConflictException;
import com.stockflow.user.dto.UserResponse;
import com.stockflow.user.entity.User;
import com.stockflow.user.mapper.UserMapper;
import com.stockflow.user.repository.UserRepository;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.password.Pbkdf2PasswordEncoder;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Locale;
import java.util.Map;

@RestController
@EnableScheduling
@RequestMapping("/api/auth")
public class Auth {
    private final UserRepository users;
    private final JdbcClient db;
    private final NimbusJwtEncoder encoder;
    private final SecretKeySpec key;
    private final Pbkdf2PasswordEncoder passwords = Pbkdf2PasswordEncoder.defaultsForSpringSecurity_v5_8();
    private final String dummy = passwords.encode("timing padding");

    public Auth(UserRepository users, JdbcClient db, @Value("${JWT_SECRET}") String secret) {
        this.users = users;
        this.db = db;
        byte[] bytes = secret.getBytes(StandardCharsets.UTF_8);
        if (bytes.length < 32) throw new IllegalStateException("JWT_SECRET requires at least 32 bytes");
        key = new SecretKeySpec(bytes, "HmacSHA256");
        encoder = new NimbusJwtEncoder(new ImmutableSecret<>(key));
    }

    @Bean
    SecurityFilterChain security(HttpSecurity http) throws Exception {
        var decoder = NimbusJwtDecoder.withSecretKey(key).build();
        decoder.setJwtValidator(JwtValidators.createDefaultWithIssuer("stockflow"));
        return http.csrf(csrf -> csrf.disable())
                .sessionManagement(m -> m.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(a -> a.requestMatchers("/api/auth/register", "/api/auth/login",
                        "/actuator/health", "/actuator/prometheus", "/error").permitAll()
                        .anyRequest().authenticated())
                .oauth2ResourceServer(r -> r.jwt(j -> j.decoder(decoder))).build();
    }

    @PostMapping("/register")
    @ResponseStatus(HttpStatus.CREATED)
    UserResponse register(@Valid @RequestBody RegisterRequest input) {
        var user = new User(input.name(), input.email(), passwords.encode(input.password()));
        try {
            db.sql("insert into users(name,email,password_hash) values(?,?,?)")
                    .params(user.getName(), user.getEmail(), user.getPasswordHash()).update();
        } catch (DuplicateKeyException e) {
            throw new ConflictException("Email already registered");
        }
        return UserMapper.toResponse(users.findByEmail(user.getEmail()).orElseThrow());
    }

    record Login(@NotBlank @Size(max=255) String email, @NotNull @Size(max=128) String password) {
        public String toString() { return "Login[REDACTED]"; }
    }

    @PostMapping("/login")
    Map<String,String> login(@Valid @RequestBody Login input) {
        var user = users.findByEmail(input.email().strip().toLowerCase(Locale.ROOT));
        if (!passwords.matches(input.password(), user.map(User::getPasswordHash).orElse(dummy))
                || !user.map(User::isEnabled).orElse(false))
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid credentials");
        var now = Instant.now();
        var claims = JwtClaimsSet.builder().issuer("stockflow").subject(user.get().getId().toString())
                .issuedAt(now).expiresAt(now.plusSeconds(1800)).build();
        var header = JwsHeader.with(MacAlgorithm.HS256).build();
        return Map.of("accessToken", encoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue());
    }
}
