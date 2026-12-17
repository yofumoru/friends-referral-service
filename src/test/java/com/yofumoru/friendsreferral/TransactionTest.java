package com.yofumoru.friendsreferral;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import com.yofumoru.friendsreferral.friendship.FriendRequestAcceptanceService;
import com.yofumoru.friendsreferral.registration.RegistrationService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.server.ResponseStatusException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:transactions;MODE=PostgreSQL;DB_CLOSE_DELAY=-1"
                + ";INIT=CREATE DOMAIN IF NOT EXISTS TIMESTAMPTZ AS TIMESTAMP WITH TIME ZONE",
        "spring.datasource.username=sa",
        "spring.datasource.password="
})
class TransactionTest {

    @Autowired private JdbcClient jdbc;
    @Autowired private RegistrationService registration;
    @Autowired private FriendRequestAcceptanceService acceptance;
    @Autowired private PasswordEncoder passwords;

    private long inviter;
    private long sender;
    private long requestId;

    @BeforeEach
    void prepareData() {
        jdbc.sql("DELETE FROM friendships").update();
        jdbc.sql("DELETE FROM friend_requests").update();
        jdbc.sql("DELETE FROM referral_invitations").update();
        jdbc.sql("DELETE FROM referral_codes").update();
        jdbc.sql("DELETE FROM users").update();
        jdbc.sql("INSERT INTO users (email, password_hash) VALUES ('a@example.test', 'a'), ('b@example.test', 'b')")
                .update();
        inviter = jdbc.sql("SELECT MIN(id) FROM users").query(Long.class).single();
        sender = jdbc.sql("SELECT MAX(id) FROM users").query(Long.class).single();
        jdbc.sql("INSERT INTO referral_codes (code, user_id) VALUES ('ABC', ?)").param(inviter).update();
        jdbc.sql("INSERT INTO friend_requests (sender_id, recipient_id) VALUES (?, ?)")
                .params(sender, inviter).update();
        requestId = jdbc.sql("SELECT id FROM friend_requests").query(Long.class).single();
    }

    @Test
    void registrationStoresOneInvitationAndRejectsDuplicateEmail() {
        long id = registration.register("new@example.test", "password", "ABC");
        assertThatExceptionOfType(ResponseStatusException.class)
                .isThrownBy(() -> registration.register("new@example.test", "password", "ABC"))
                .satisfies(error -> assertThat(error.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));
        assertThat(jdbc.sql("SELECT inviter_id FROM referral_invitations WHERE invitee_id = ?")
                .param(id).query(Long.class).single()).isEqualTo(inviter);
        assertThat(jdbc.sql("SELECT COUNT(*) FROM referral_invitations").query(Integer.class).single()).isOne();
        String hash = jdbc.sql("SELECT password_hash FROM users WHERE id = ?").param(id).query(String.class).single();
        assertThat(passwords.matches("password", hash)).isTrue();
    }

    @Test
    void invalidCodeRollsBackUserAndAllowsRetryWithoutInvitation() {
        assertThatExceptionOfType(ResponseStatusException.class)
                .isThrownBy(() -> registration.register("new@example.test", "password", "missing"))
                .satisfies(error -> assertThat(error.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST));
        assertThat(jdbc.sql("SELECT COUNT(*) FROM users").query(Integer.class).single()).isEqualTo(2);
        registration.register("new@example.test", "password", null);
        assertThat(jdbc.sql("SELECT COUNT(*) FROM users").query(Integer.class).single()).isEqualTo(3);
        assertThat(jdbc.sql("SELECT COUNT(*) FROM referral_invitations").query(Integer.class).single()).isZero();
    }

    @Test
    void concurrentAcceptanceCreatesOneOrderedPair() throws Exception {
        var start = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var first = executor.submit(() -> {
                start.await();
                acceptance.accept(requestId, inviter);
                return null;
            });
            var second = executor.submit(() -> {
                start.countDown();
                acceptance.accept(requestId, inviter);
            });
            first.get(10, TimeUnit.SECONDS);
            second.get(10, TimeUnit.SECONDS);
        }
        assertThat(status()).isEqualTo("ACCEPTED");
        assertThat(jdbc.sql("SELECT user_high_id FROM friendships WHERE user_low_id = ?")
                .param(inviter).query(Long.class).single()).isEqualTo(sender);
        jdbc.sql("DELETE FROM friendships").update();
        acceptance.accept(requestId, inviter);
        assertThat(friendshipCount()).isZero();
    }

    @Test
    void failedFriendshipInsertRollsBackStatus() {
        jdbc.sql("INSERT INTO friendships (user_low_id, user_high_id) VALUES (?, ?)").params(inviter, sender).update();
        assertThatExceptionOfType(ResponseStatusException.class)
                .isThrownBy(() -> acceptance.accept(requestId, inviter))
                .satisfies(error -> assertThat(error.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));
        assertThat(status()).isEqualTo("PENDING");
        assertThat(friendshipCount()).isOne();
    }

    @Test
    void onlyRecipientCanAcceptAndRejectedRequestStaysRejected() {
        assertThatExceptionOfType(ResponseStatusException.class)
                .isThrownBy(() -> acceptance.accept(requestId, sender))
                .satisfies(error -> assertThat(error.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND));
        assertThat(status()).isEqualTo("PENDING");
        jdbc.sql("UPDATE friend_requests SET status = 'REJECTED'").update();
        assertThatExceptionOfType(ResponseStatusException.class)
                .isThrownBy(() -> acceptance.accept(requestId, inviter))
                .satisfies(error -> assertThat(error.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));
        assertThat(status()).isEqualTo("REJECTED");
        assertThat(friendshipCount()).isZero();
    }

    private String status() {
        return jdbc.sql("SELECT status FROM friend_requests WHERE id = ?").param(requestId).query(String.class).single();
    }

    private int friendshipCount() {
        return jdbc.sql("SELECT COUNT(*) FROM friendships").query(Integer.class).single();
    }
}
