package com.yofumoru.friendsreferral.friendship;

import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.web.server.ResponseStatusException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:friendrequests;MODE=PostgreSQL;DB_CLOSE_DELAY=-1"
                + ";INIT=CREATE DOMAIN IF NOT EXISTS TIMESTAMPTZ AS TIMESTAMP WITH TIME ZONE",
        "spring.datasource.username=sa",
        "spring.datasource.password="
})
@AutoConfigureMockMvc
class FriendRequestTest {

    private static final String API = "/api/friend-requests";
    private static final String PASSWORD = "test-password";

    @Autowired private JdbcClient jdbc;
    @Autowired private PasswordEncoder passwords;
    @Autowired private MockMvc mvc;
    @Autowired private FriendRequestService requests;
    @Autowired private FriendRequestAcceptanceService acceptance;

    private long ivan;
    private long alex;
    private long other;

    @BeforeEach
    void prepareData() {
        jdbc.sql("DELETE FROM friendships").update();
        jdbc.sql("DELETE FROM friend_requests").update();
        jdbc.sql("DELETE FROM referral_invitations").update();
        jdbc.sql("DELETE FROM referral_codes").update();
        jdbc.sql("DELETE FROM users").update();
        String hash = passwords.encode(PASSWORD);
        ivan = insert("ivan", hash);
        alex = insert("alex", hash);
        other = insert("other", hash);
    }

    @Test
    void sendsOnceAndShowsOnlyRecipientsPendingInbox() throws Exception {
        var sender = login("ivan");
        var recipient = login("alex");
        var outsider = login("other");
        long id = send(sender, alex);
        assertThat(send(sender, alex)).isEqualTo(id);
        send(outsider, ivan);

        mvc.perform(get(API + "/incoming").session(recipient.session()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].id").value(id))
                .andExpect(jsonPath("$[0].senderId").value(ivan))
                .andExpect(jsonPath("$[0].recipientId").value(alex))
                .andExpect(jsonPath("$[0].status").value("PENDING"));
        mvc.perform(get(API + "/incoming").session(outsider.session()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(0));
        mvc.perform(get(API + "/incoming").session(sender.session()))
                .andExpect(status().isOk()).andExpect(jsonPath("$[0].senderId").value(other));

        assertThat(count("friend_requests")).isEqualTo(2);
        assertThat(count("friendships")).isZero();
    }

    @Test
    void rejectsInvalidSelfMissingAndReciprocalRequests() throws Exception {
        var sender = login("ivan");
        var recipient = login("alex");
        sendRaw(sender, "{}").andExpect(status().isBadRequest());
        sendRaw(sender, "{\"recipientId\":0}").andExpect(status().isBadRequest());
        sendRaw(sender, body(ivan)).andExpect(status().isBadRequest());
        sendRaw(sender, body(Long.MAX_VALUE)).andExpect(status().isNotFound());
        assertThat(count("friend_requests")).isZero();
        send(sender, alex);
        sendRaw(recipient, body(ivan)).andExpect(status().isConflict());
        assertThat(count("friend_requests")).isOne();
    }

    @Test
    void acceptsOnlyAsRecipientAndNeverRestoresDeletedFriendship() throws Exception {
        var sender = login("ivan");
        var recipient = login("alex");
        var outsider = login("other");
        long id = send(sender, alex);
        decide(sender, id, "accept").andExpect(status().isNotFound());
        decide(outsider, id, "accept").andExpect(status().isNotFound());
        decide(recipient, Long.MAX_VALUE, "accept").andExpect(status().isNotFound());
        assertThat(requestStatus(id)).isEqualTo("PENDING");
        decide(recipient, id, "accept").andExpect(status().isNoContent());
        decide(recipient, id, "accept").andExpect(status().isNoContent());
        assertThat(requestStatus(id)).isEqualTo("ACCEPTED");
        assertThat(count("friendships")).isOne();
        assertThat(jdbc.sql("SELECT user_low_id FROM friendships").query(Long.class).single())
                .isEqualTo(Math.min(ivan, alex));
        assertThat(jdbc.sql("SELECT user_high_id FROM friendships").query(Long.class).single())
                .isEqualTo(Math.max(ivan, alex));
        decide(recipient, id, "reject").andExpect(status().isConflict());
        sendRaw(sender, body(alex)).andExpect(status().isConflict());
        sendRaw(recipient, body(ivan)).andExpect(status().isConflict());
        mvc.perform(get(API + "/incoming").session(recipient.session()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(0));
        jdbc.sql("DELETE FROM friendships").update();
        decide(recipient, id, "accept").andExpect(status().isNoContent());
        assertThat(count("friendships")).isZero();
        assertThat(requestStatus(id)).isEqualTo("ACCEPTED");
        assertThat(send(sender, alex)).isNotEqualTo(id);
    }

    @Test
    void rejectsOnlyAsRecipientAndAllowsNewRequest() throws Exception {
        var sender = login("ivan");
        var recipient = login("alex");
        var outsider = login("other");
        long id = send(sender, alex);
        decide(sender, id, "reject").andExpect(status().isNotFound());
        decide(outsider, id, "reject").andExpect(status().isNotFound());
        decide(recipient, Long.MAX_VALUE, "reject").andExpect(status().isNotFound());
        assertThat(requestStatus(id)).isEqualTo("PENDING");
        decide(recipient, id, "reject").andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("REJECTED"));
        decide(recipient, id, "reject").andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("REJECTED"));
        decide(recipient, id, "accept").andExpect(status().isConflict());
        assertThat(requestStatus(id)).isEqualTo("REJECTED");
        assertThat(count("friendships")).isZero();
        mvc.perform(get(API + "/incoming").session(recipient.session()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(0));
        long next = send(sender, alex);
        assertThat(next).isNotEqualTo(id);
        assertThat(requestStatus(next)).isEqualTo("PENDING");
        assertThat(requestStatus(id)).isEqualTo("REJECTED");
        assertThat(count("friend_requests")).isEqualTo(2);
    }

    @Test
    void requiresSessionAndCsrf() throws Exception {
        mvc.perform(get(API + "/incoming")).andExpect(status().isUnauthorized());
        var sender = login("ivan");
        mvc.perform(post(API).session(sender.session())
                        .contentType(MediaType.APPLICATION_JSON).content(body(alex)))
                .andExpect(status().isForbidden());
        assertThat(count("friend_requests")).isZero();
    }

    @Test
    void simultaneousSameDirectionReturnsSameId() throws Exception {
        var results = parallel(() -> requests.send(ivan, alex), () -> requests.send(ivan, alex));
        assertThat(results.first().id()).isEqualTo(results.second().id());
        assertThat(count("friend_requests")).isOne();
    }

    @Test
    void simultaneousReciprocalRequestsCreateOnePendingRow() throws Exception {
        var results = parallel(() -> sendStatus(ivan, alex), () -> sendStatus(alex, ivan));
        assertThat(results.first()).isIn(200, 409);
        assertThat(results.second()).isIn(200, 409).isNotEqualTo(results.first());
        assertThat(count("friend_requests")).isOne();
        assertThat(count("friendships")).isZero();
    }

    @Test
    void simultaneousAcceptAndRejectChooseOnlyOneDecision() throws Exception {
        long id = requests.send(ivan, alex).id();
        var results = parallel(
                () -> decisionStatus(() -> acceptance.accept(id, alex)),
                () -> decisionStatus(() -> requests.reject(id, alex)));
        assertThat(results.first()).isIn(204, 409);
        assertThat(results.second()).isIn(204, 409).isNotEqualTo(results.first());
        if (results.first() == 204) {
            assertThat(requestStatus(id)).isEqualTo("ACCEPTED");
            assertThat(count("friendships")).isOne();
        } else {
            assertThat(requestStatus(id)).isEqualTo("REJECTED");
            assertThat(count("friendships")).isZero();
        }
    }

    @Test
    void simultaneousSendAndAcceptDoNotLeaveAnotherPendingRequest() throws Exception {
        long id = requests.send(ivan, alex).id();
        var results = parallel(
                () -> sendStatus(ivan, alex),
                () -> decisionStatus(() -> acceptance.accept(id, alex)));
        assertThat(results.first()).isIn(200, 409);
        assertThat(results.second()).isEqualTo(204);
        assertThat(requestStatus(id)).isEqualTo("ACCEPTED");
        assertThat(count("friend_requests")).isOne();
        assertThat(count("friendships")).isOne();
    }

    private int sendStatus(long from, long to) {
        try {
            requests.send(from, to);
            return 200;
        } catch (ResponseStatusException e) {
            return e.getStatusCode().value();
        }
    }

    private int decisionStatus(Runnable action) {
        try {
            action.run();
            return 204;
        } catch (ResponseStatusException e) {
            return e.getStatusCode().value();
        }
    }

    private <T> Pair<T> parallel(Callable<T> a, Callable<T> b) throws Exception {
        var ready = new CountDownLatch(2);
        var start = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var first = pool.submit(() -> {
                ready.countDown();
                start.await();
                return a.call();
            });
            var second = pool.submit(() -> {
                ready.countDown();
                start.await();
                return b.call();
            });
            try {
                assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            } finally {
                start.countDown();
            }
            return new Pair<>(first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS));
        }
    }

    private long insert(String name, String hash) {
        String email = name + "@example.test";
        jdbc.sql("INSERT INTO users (email, password_hash) VALUES (?, ?)").params(email, hash).update();
        return jdbc.sql("SELECT id FROM users WHERE email = ?").param(email).query(Long.class).single();
    }

    private long send(Session session, long recipientId) throws Exception {
        String json = sendRaw(session, body(recipientId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.recipientId").value(recipientId))
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andReturn().getResponse().getContentAsString();
        Number id = JsonPath.read(json, "$.id");
        return id.longValue();
    }

    private ResultActions sendRaw(Session session, String body) throws Exception {
        return mvc.perform(post(API).session(session.session()).header(session.header(), session.token())
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private ResultActions decide(Session session, long id, String action) throws Exception {
        return mvc.perform(post(API + "/{id}/" + action, id)
                .session(session.session()).header(session.header(), session.token()));
    }

    private String body(long recipientId) {
        return "{\"recipientId\":" + recipientId + "}";
    }

    private Session login(String name) throws Exception {
        var before = csrf(null);
        mvc.perform(post("/api/auth/login").session(before.session())
                        .header(before.header(), before.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"%s@example.test","password":"%s"}
                                """.formatted(name, PASSWORD)))
                .andExpect(status().isOk());
        return csrf(before.session());
    }

    private Session csrf(MockHttpSession session) throws Exception {
        var request = get("/api/auth/csrf");
        if (session != null) {
            request.session(session);
        }
        var result = mvc.perform(request).andExpect(status().isOk()).andReturn();
        var json = JsonPath.parse(result.getResponse().getContentAsString());
        return new Session((MockHttpSession) result.getRequest().getSession(false),
                json.read("$.headerName"), json.read("$.token"));
    }

    private int count(String table) {
        return jdbc.sql("SELECT COUNT(*) FROM " + table).query(Integer.class).single();
    }

    private String requestStatus(long id) {
        return jdbc.sql("SELECT status FROM friend_requests WHERE id = ?")
                .param(id).query(String.class).single();
    }

    private record Session(MockHttpSession session, String header, String token) {
    }

    private record Pair<T>(T first, T second) {
    }
}
