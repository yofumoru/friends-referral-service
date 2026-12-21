package com.yofumoru.friendsreferral;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;

import com.yofumoru.friendsreferral.auth.AccountPrincipal;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:friends;MODE=PostgreSQL;DB_CLOSE_DELAY=-1"
                + ";INIT=CREATE DOMAIN IF NOT EXISTS TIMESTAMPTZ AS TIMESTAMP WITH TIME ZONE",
        "spring.datasource.username=sa",
        "spring.datasource.password="
})
@AutoConfigureMockMvc
class FriendsControllerTest {

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    long aliceId;
    long bobId;
    long carolId;

    @BeforeEach
    void prepareData() {
        jdbc.sql("DELETE FROM friendships").update();
        jdbc.sql("DELETE FROM friend_requests").update();
        jdbc.sql("DELETE FROM referral_invitations").update();
        jdbc.sql("DELETE FROM referral_codes").update();
        jdbc.sql("DELETE FROM users").update();

        aliceId = insertUser("alice@test.local");
        bobId = insertUser("bob@test.local");
        carolId = insertUser("carol@test.local");

        jdbc.sql("INSERT INTO friendships (user_low_id, user_high_id) VALUES (:low, :high)")
                .param("low", Math.min(aliceId, bobId))
                .param("high", Math.max(aliceId, bobId))
                .update();
    }

    long insertUser(String email) {
        jdbc.sql("INSERT INTO users (email, password_hash) VALUES (:email, 'hash')")
                .param("email", email)
                .update();
        return jdbc.sql("SELECT id FROM users WHERE email = :email")
                .param("email", email)
                .query(Long.class)
                .single();
    }

    @Test
    void listReturnsFriendsForBothSides() throws Exception {
        AccountPrincipal alice = new AccountPrincipal(aliceId, "alice@test.local", "hash");
        AccountPrincipal bob = new AccountPrincipal(bobId, "bob@test.local", "hash");

        mvc.perform(get("/api/friends").with(user(alice)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].id").value(bobId));

        mvc.perform(get("/api/friends").with(user(bob)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].id").value(aliceId));
    }

    @Test
    void listIsEmptyWhenNoFriends() throws Exception {
        AccountPrincipal carol = new AccountPrincipal(carolId, "carol@test.local", "hash");

        mvc.perform(get("/api/friends").with(user(carol)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));
    }

    @Test
    void deleteRemovesFriendshipForBothSides() throws Exception {
        AccountPrincipal alice = new AccountPrincipal(aliceId, "alice@test.local", "hash");

        mvc.perform(delete("/api/friends/" + bobId).with(user(alice)).with(csrf()))
                .andExpect(status().isNoContent());

        mvc.perform(get("/api/friends").with(user(alice)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));
    }

    @Test
    void deleteTwiceReturns204() throws Exception {
        AccountPrincipal alice = new AccountPrincipal(aliceId, "alice@test.local", "hash");

        mvc.perform(delete("/api/friends/" + bobId).with(user(alice)).with(csrf()))
                .andExpect(status().isNoContent());
        mvc.perform(delete("/api/friends/" + bobId).with(user(alice)).with(csrf()))
                .andExpect(status().isNoContent());
    }

    @Test
    void deleteSelfReturns400() throws Exception {
        AccountPrincipal alice = new AccountPrincipal(aliceId, "alice@test.local", "hash");

        mvc.perform(delete("/api/friends/" + aliceId).with(user(alice)).with(csrf()))
                .andExpect(status().isBadRequest());
    }
}