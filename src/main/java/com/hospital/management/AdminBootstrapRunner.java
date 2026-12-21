package com.hospital.management;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.context.annotation.Profile;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.core.env.Environment;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

import java.util.Locale;

/** Creates one first administrator only when no administrator exists and both bootstrap variables are supplied. */
@Component
@Profile("!safe-startup")
@Order(3)
class AdminBootstrapRunner implements ApplicationRunner {
    private final Environment environment;
    private final UserRepository users;
    private final PasswordEncoder passwordEncoder;

    AdminBootstrapRunner(Environment environment, UserRepository users, PasswordEncoder passwordEncoder) {
        this.environment = environment;
        this.users = users;
        this.passwordEncoder = passwordEncoder;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (users.existsByRole(Role.ADMIN)) return;

        String email = environment.getProperty("ADMIN_BOOTSTRAP_EMAIL");
        String password = environment.getProperty("ADMIN_BOOTSTRAP_PASSWORD");
        if ((email == null || email.isBlank()) && (password == null || password.isBlank())) return;
        if (email == null || email.isBlank() || password == null || password.length() < 16) {
            throw new IllegalStateException("Initial admin bootstrap requires ADMIN_BOOTSTRAP_EMAIL and a password of at least 16 characters.");
        }

        String normalizedEmail = email.trim().toLowerCase(Locale.ROOT);
        if (!normalizedEmail.matches("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$")) {
            throw new IllegalStateException("ADMIN_BOOTSTRAP_EMAIL must be a valid email address.");
        }
        if (users.findByEmail(normalizedEmail).isPresent()) {
            throw new IllegalStateException("ADMIN_BOOTSTRAP_EMAIL is already assigned to a non-admin account.");
        }

        User admin = new User("CarePoint Administrator", normalizedEmail,
                passwordEncoder.encode(password), Role.ADMIN);
        try {
            users.saveAndFlush(admin);
        } catch (DataIntegrityViolationException race) {
            if (!users.existsByRole(Role.ADMIN)) throw race;
        }
    }
}
