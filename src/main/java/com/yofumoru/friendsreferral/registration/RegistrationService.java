package com.yofumoru.friendsreferral.registration;

import java.util.Objects;

import org.jspecify.annotations.Nullable;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class RegistrationService {

    private final JdbcClient jdbc;
    private final PasswordEncoder passwords;

    public RegistrationService(JdbcClient jdbc, PasswordEncoder passwords) {
        this.jdbc = jdbc;
        this.passwords = passwords;
    }

    @Transactional
    public long register(String email, String password, @Nullable String referralCode) {
        var key = new GeneratedKeyHolder();
        try {
            jdbc.sql("INSERT INTO users (email, password_hash) VALUES (:email, :hash)")
                    .param("email", email)
                    .param("hash", passwords.encode(password))
                    .update(key, "id");
        } catch (DuplicateKeyException duplicate) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Email already registered", duplicate);
        }

        long userId = Objects.requireNonNull(key.getKey()).longValue();
        if (referralCode != null) {
            int inserted = jdbc.sql("""
                    INSERT INTO referral_invitations (inviter_id, invitee_id)
                    SELECT user_id, :userId FROM referral_codes WHERE code = :code
                    """)
                    .param("userId", userId)
                    .param("code", referralCode)
                    .update();
            if (inserted == 0) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid referral code");
            }
        }
        return userId;
    }
}
