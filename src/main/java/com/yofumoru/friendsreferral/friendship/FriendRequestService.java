package com.yofumoru.friendsreferral.friendship;

import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
class FriendRequestService {

    private final JdbcClient jdbc;

    FriendRequestService(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional
    public FriendRequest send(long senderId, long recipientId) {
        if (recipientId <= 0 || senderId == recipientId) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }

        long low = Math.min(senderId, recipientId);
        long high = Math.max(senderId, recipientId);

        // Always lock the same user rows in the same order, even for reciprocal requests.
        lockUser(low);
        lockUser(high);

        // Read pending requests before checking friendships: acceptance may commit
        // between these reads. Do not lock request rows here (acceptance owns that lock).
        var pending = jdbc.sql("""
                SELECT id, sender_id, recipient_id, status FROM friend_requests
                WHERE status = 'PENDING'
                    AND ((sender_id = :low AND recipient_id = :high)
                      OR (sender_id = :high AND recipient_id = :low))
                """)
                .param("low", low)
                .param("high", high)
                .query((row, index) -> new FriendRequest(row.getLong("id"),
                        row.getLong("sender_id"), row.getLong("recipient_id"), row.getString("status")))
                .optional();

        boolean friends = jdbc.sql("""
                SELECT COUNT(*) FROM friendships
                WHERE user_low_id = :low AND user_high_id = :high
                """)
                .param("low", low)
                .param("high", high)
                .query(Long.class).single() > 0;
        if (friends) {
            throw new ResponseStatusException(HttpStatus.CONFLICT);
        }

        if (pending.isPresent()) {
            var existing = pending.get();
            if (existing.senderId() == senderId) {
                return existing;
            }
            throw new ResponseStatusException(HttpStatus.CONFLICT);
        }

        var key = new GeneratedKeyHolder();
        jdbc.sql("""
                INSERT INTO friend_requests (sender_id, recipient_id, status)
                VALUES (:sender, :recipient, 'PENDING')
                """)
                .param("sender", senderId)
                .param("recipient", recipientId)
                .update(key, "id");

        return new FriendRequest(key.getKey().longValue(), senderId, recipientId, "PENDING");
    }

    @Transactional(readOnly = true)
    public List<FriendRequest> incoming(long recipientId) {
        return jdbc.sql("""
                SELECT id, sender_id, recipient_id, status FROM friend_requests
                WHERE recipient_id = :recipient AND status = 'PENDING'
                ORDER BY id
                """)
                .param("recipient", recipientId)
                .query((row, index) -> new FriendRequest(row.getLong("id"),
                        row.getLong("sender_id"), row.getLong("recipient_id"), row.getString("status")))
                .list();
    }

    @Transactional
    public void reject(long requestId, long recipientId) {
        String status = jdbc.sql("""
                SELECT status FROM friend_requests
                WHERE id = :id AND recipient_id = :recipient
                FOR UPDATE
                """)
                .param("id", requestId)
                .param("recipient", recipientId)
                .query(String.class)
                .optional()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));

        if ("REJECTED".equals(status)) {
            return;
        }
        if (!"PENDING".equals(status)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT);
        }
        jdbc.sql("UPDATE friend_requests SET status = 'REJECTED' WHERE id = :id")
                .param("id", requestId)
                .update();
    }

    private void lockUser(long userId) {
        jdbc.sql("SELECT id FROM users WHERE id = :id FOR UPDATE")
                .param("id", userId)
                .query(Long.class)
                .optional()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }

    record FriendRequest(long id, long senderId, long recipientId, String status) {
    }
}
