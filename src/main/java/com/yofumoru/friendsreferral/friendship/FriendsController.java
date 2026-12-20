package com.yofumoru.friendsreferral.friendship;

import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import com.yofumoru.friendsreferral.auth.AccountPrincipal;

@RestController
@RequestMapping("/api/friends")
class FriendsController {

    private final JdbcClient jdbc;

    FriendsController(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @GetMapping
    List<FriendResponse> list(@AuthenticationPrincipal AccountPrincipal account) {
        long me = account.id();

        return jdbc.sql("""
                SELECT u.id, u.email
                FROM friendships f
                JOIN users u ON u.id = CASE
                    WHEN f.user_low_id = :me THEN f.user_high_id
                    ELSE f.user_low_id
                END
                WHERE f.user_low_id = :me OR f.user_high_id = :me
                ORDER BY u.id
                """)
                .param("me", me)
                .query((row, index) -> new FriendResponse(row.getLong("id"), row.getString("email")))
                .list();
    }

    @DeleteMapping("/{friendId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void delete(@PathVariable long friendId, @AuthenticationPrincipal AccountPrincipal account) {
        long me = account.id();

        if (friendId == me) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Cannot delete yourself");
        }

        long low = Math.min(me, friendId);
        long high = Math.max(me, friendId);

        jdbc.sql("DELETE FROM friendships WHERE user_low_id = :low AND user_high_id = :high")
                .param("low", low)
                .param("high", high)
                .update();
    }

    record FriendResponse(long id, String email) {
    }
}