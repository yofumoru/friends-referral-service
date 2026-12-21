package com.yofumoru.friendsreferral;

import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@EnabledIfEnvironmentVariable(named = "POSTGRES_TESTS", matches = "true")
@SpringBootTest(properties = {
        "spring.datasource.url=" + PostgresTestDatabase.URL,
        "spring.datasource.username=" + PostgresTestDatabase.USER,
        "spring.datasource.password=" + PostgresTestDatabase.PASSWORD,
        "spring.datasource.hikari.connection-init-sql=SET lock_timeout TO '10s'"
})
@AutoConfigureMockMvc
class PostgresConcurrencyTest {
    @Autowired MockMvc mvc;
    @Autowired JdbcClient jdbc;
    private RestApiTestClient api;
    private String prefix;

    @BeforeEach
    void setUp() {
        PostgresTestDatabase.requireDedicatedDatabase(jdbc);
        prefix = "integration-" + UUID.randomUUID() + "-";
        api = new RestApiTestClient(mvc);
    }

    @AfterEach
    void cleanUp() {
        if (prefix != null) PostgresTestDatabase.clean(jdbc, prefix);
    }

    @Test
    void concurrentRegistrationCreatesOneUserAndOneInvitation() throws Exception {
        long inviter = api.register(email("inviter"), null);
        var owner = api.login(email("inviter"), inviter);
        String code = api.invitation(owner).code();
        String newEmail = email("invitee");
        var guest1 = api.guest();
        var guest2 = api.guest();
        var results = parallel(
                () -> api.register(guest1, newEmail, code).andReturn(),
                () -> api.register(guest2, newEmail, code).andReturn());

        assertThat(results.first().getResponse().getStatus()).isIn(201, 409);
        assertThat(results.second().getResponse().getStatus()).isIn(201, 409)
                .isNotEqualTo(results.first().getResponse().getStatus());
        MvcResult success = results.first().getResponse().getStatus() == 201 ? results.first() : results.second();
        long invitee = RestApiTestClient.id(success);
        assertThat(count("SELECT COUNT(*) FROM users WHERE email = ?", newEmail)).isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM referral_invitations WHERE inviter_id = ?", inviter)).isEqualTo(1);
        assertThat(jdbc.sql("SELECT inviter_id FROM referral_invitations WHERE invitee_id = ?")
                .param(invitee).query(Long.class).single()).isEqualTo(inviter);
        api.invited(owner, new RestApiTestClient.InvitedUser(invitee, newEmail));
        api.login(newEmail, invitee);
    }

    @Test
    void concurrentSendingAndAcceptanceCreateOneRequestAndFriendship() throws Exception {
        long sender = api.register(email("sender"), null);
        long recipient = api.register(email("recipient"), null);
        var sender1 = api.login(email("sender"), sender);
        var sender2 = api.login(email("sender"), sender);
        var sent = parallel(() -> api.sendRequest(sender1, recipient), () -> api.sendRequest(sender2, recipient));
        assertThat(sent.first()).isEqualTo(sent.second());
        long requestId = sent.first();
        assertThat(count("SELECT COUNT(*) FROM friend_requests WHERE sender_id = ? AND recipient_id = ?",
                sender, recipient)).isEqualTo(1);

        var recipient1 = api.login(email("recipient"), recipient);
        var recipient2 = api.login(email("recipient"), recipient);
        var accepted = parallel(() -> api.accept(recipient1, requestId).andReturn().getResponse().getStatus(),
                () -> api.accept(recipient2, requestId).andReturn().getResponse().getStatus());
        assertThat(accepted.first()).isEqualTo(204);
        assertThat(accepted.second()).isEqualTo(204);
        assertThat(requestStatus(requestId)).isEqualTo("ACCEPTED");
        assertThat(friendshipCount(sender, recipient)).isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM friend_requests WHERE sender_id = ? AND recipient_id = ?",
                sender, recipient)).isEqualTo(1);
        api.emptyIncoming(recipient1);
        api.friends(sender1, recipient, email("recipient"));
        api.friends(recipient1, sender, email("sender"));
    }

    @Test
    void invalidCodeRollsBackRegistrationAndAllowsRetry() throws Exception {
        String user = email("rollback");
        api.register(api.guest(), user, "missing-" + UUID.randomUUID()).andExpect(status().isBadRequest());
        assertThat(count("SELECT COUNT(*) FROM users WHERE email = ?", user)).isZero();
        assertThat(count("SELECT COUNT(*) FROM referral_invitations i JOIN users u ON i.invitee_id = u.id WHERE u.email = ?", user)).isZero();
        long id = api.register(user, null);
        assertThat(count("SELECT COUNT(*) FROM users WHERE email = ?", user)).isEqualTo(1);
        api.login(user, id);
    }

    @Test
    void failedFriendshipInsertRollsBackRequestStatus() throws Exception {
        long sender = api.register(email("sender"), null);
        long recipient = api.register(email("recipient"), null);
        var senderSession = api.login(email("sender"), sender);
        var recipientSession = api.login(email("recipient"), recipient);
        long request = api.sendRequest(senderSession, recipient);
        // Deliberate conflicting row: the service must roll back its status update on duplicate key.
        jdbc.sql("INSERT INTO friendships(user_low_id, user_high_id) VALUES (?, ?)")
                .params(Math.min(sender, recipient), Math.max(sender, recipient)).update();
        api.accept(recipientSession, request).andExpect(status().isConflict());
        assertThat(requestStatus(request)).isEqualTo("PENDING");
        assertThat(friendshipCount(sender, recipient)).isEqualTo(1);
        api.incoming(recipientSession, request, sender, recipient);
    }

    private String email(String name) { return prefix + name + "@example.test"; }
    private long count(String sql, Object... params) {
        return jdbc.sql(sql).params(params).query(Long.class).single();
    }
    private String requestStatus(long id) {
        return jdbc.sql("SELECT status FROM friend_requests WHERE id = ?").param(id).query(String.class).single();
    }
    private long friendshipCount(long first, long second) {
        return count("SELECT COUNT(*) FROM friendships WHERE user_low_id = ? AND user_high_id = ?",
                Math.min(first, second), Math.max(first, second));
    }

    /** Both workers signal readiness before either operation is allowed to start. */
    private <T> Pair<T> parallel(Callable<T> first, Callable<T> second) throws Exception {
        var ready = new CountDownLatch(2);
        var start = new CountDownLatch(1);
        var executor = Executors.newFixedThreadPool(2);
        try {
            var a = executor.submit(() -> { ready.countDown(); start.await(); return first.call(); });
            var b = executor.submit(() -> { ready.countDown(); start.await(); return second.call(); });
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            return new Pair<>(a.get(30, TimeUnit.SECONDS), b.get(30, TimeUnit.SECONDS));
        } finally {
            start.countDown();
            executor.shutdownNow();
        }
    }
    private record Pair<T>(T first, T second) {}
}
