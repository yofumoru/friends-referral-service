package com.yofumoru.friendsreferral.friendship;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class FriendRequestAcceptanceService {

    private final JdbcClient jdbc;

    public FriendRequestAcceptanceService(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional
    public void accept(long requestId, long recipientId) {
        var request = jdbc.sql("""
                SELECT sender_id, status FROM friend_requests
                WHERE id = :id AND recipient_id = :recipient
                FOR UPDATE
                """)
                .param("id", requestId)
                .param("recipient", recipientId)
                .query((row, index) -> new Request(row.getLong("sender_id"), row.getString("status")))
                .optional()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));

        if ("ACCEPTED".equals(request.status())) {
            return;
        }
        if (!"PENDING".equals(request.status())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT);
        }

        jdbc.sql("UPDATE friend_requests SET status = 'ACCEPTED' WHERE id = :id")
                .param("id", requestId)
                .update();
        try {
            jdbc.sql("INSERT INTO friendships (user_low_id, user_high_id) VALUES (:low, :high)")
                    .param("low", Math.min(request.senderId(), recipientId))
                    .param("high", Math.max(request.senderId(), recipientId))
                    .update();
        } catch (DuplicateKeyException duplicate) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Friendship already exists", duplicate);
        }
    }

    private record Request(long senderId, String status) {
    }
}
