package com.yofumoru.friendsreferral.referral;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ReferralService {

    private final JdbcClient jdbc;

    public ReferralService(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional
    public String getOrCreateCode(long ownerId) {
        return codeFor(ownerId).orElseGet(() -> createCode(ownerId));
    }

    private Optional<String> codeFor(long ownerId) {
        return jdbc.sql("SELECT code FROM referral_codes WHERE user_id = :ownerId")
                .param("ownerId", ownerId)
                .query(String.class)
                .optional();
    }

    private String createCode(long ownerId) {
        for (int attempt = 0; attempt < 3; attempt++) {
            String code = UUID.randomUUID().toString();
            int inserted = jdbc.sql("""
                    INSERT INTO referral_codes (user_id, code) VALUES (:ownerId, :code)
                    ON CONFLICT DO NOTHING
                    """)
                    .param("ownerId", ownerId)
                    .param("code", code)
                    .update();
            if (inserted == 1) {
                return code;
            }

            // A concurrent request may have created this owner's code. Retry only for a UUID collision.
            var existing = codeFor(ownerId);
            if (existing.isPresent()) {
                return existing.get();
            }
        }
        throw new IllegalStateException("Could not allocate a unique referral code");
    }

    public List<Invitee> invited(long ownerId) {
        return jdbc.sql("""
                SELECT u.id, u.email, i.created_at
                FROM referral_invitations i
                JOIN users u ON u.id = i.invitee_id
                WHERE i.inviter_id = :ownerId
                ORDER BY i.created_at DESC, u.id DESC
                """)
                .param("ownerId", ownerId)
                .query((row, number) -> new Invitee(row.getLong("id"), row.getString("email"),
                        row.getTimestamp("created_at").toInstant()))
                .list();
    }

    public record Invitee(long id, String email, Instant invitedAt) {
    }
}
