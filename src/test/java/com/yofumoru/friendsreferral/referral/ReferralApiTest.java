package com.yofumoru.friendsreferral.referral;

import java.util.Collections;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.web.util.UriComponentsBuilder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:referral-api;MODE=PostgreSQL;DB_CLOSE_DELAY=-1"
                + ";INIT=CREATE DOMAIN IF NOT EXISTS TIMESTAMPTZ AS TIMESTAMP WITH TIME ZONE",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "referral.registration-url=https://example.test/register"
})
@AutoConfigureMockMvc
class ReferralApiTest {

    @Autowired private MockMvc mvc;
    @Autowired private ReferralService referrals;
    @Autowired private JdbcClient jdbc;

    @Test
    void acceptsCodeFromLinkAndShowsOnlyDirectInviteesAfterUnfriending() throws Exception {
        long owner = register("owner@example.test", null);
        var session = login("owner@example.test");
        mvc.perform(get("/api/referrals/invited").session(session))
                .andExpect(status().isOk()).andExpect(jsonPath("$").isEmpty());

        var invitation = issue(session);
        for (int i = 1; i < 10; i++) {
            assertThat(issue(session)).isEqualTo(invitation);
        }
        assertThat(invitation.link()).isEqualTo("https://example.test/register?ref=" + invitation.code());
        String ref = UriComponentsBuilder.fromUriString(invitation.link()).build().getQueryParams().getFirst("ref");
        long first = register("first@example.test", ref);
        var other = issue(login("first@example.test"));
        assertThat(other.code()).isNotEqualTo(invitation.code());
        register("indirect@example.test", other.code());
        long second = register("second@example.test", invitation.code());

        jdbc.sql("INSERT INTO friendships (user_low_id, user_high_id) VALUES (?, ?)").params(owner, first).update();
        jdbc.sql("DELETE FROM friendships WHERE user_low_id = ? AND user_high_id = ?").params(owner, first).update();

        mvc.perform(get("/api/referrals/invited").session(session).param("inviterId", Long.toString(first)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].id").value(second))
                .andExpect(jsonPath("$[1].id").value(first))
                .andExpect(jsonPath("$[1].email").value("first@example.test"))
                .andExpect(jsonPath("$[1].invitedAt").isNotEmpty())
                .andExpect(jsonPath("$[1].passwordHash").doesNotExist());
    }

    @Test
    void requiresSessionAndCsrf() throws Exception {
        mvc.perform(get("/api/referrals/invited")).andExpect(status().isUnauthorized());
        mvc.perform(withCsrf("/api/referrals/code", new MockHttpSession())).andExpect(status().isUnauthorized());
        register("secure@example.test", null);
        mvc.perform(post("/api/referrals/code").session(login("secure@example.test")))
                .andExpect(status().isForbidden());
    }

    @Test
    void concurrentRequestsShareOneCode() throws Exception {
        long owner = register("race@example.test", null);
        var start = new CyclicBarrier(4);
        try (var pool = Executors.newFixedThreadPool(4)) {
            Callable<String> issue = () -> {
                start.await(5, TimeUnit.SECONDS);
                return referrals.getOrCreateCode(owner);
            };
            var results = pool.invokeAll(Collections.nCopies(4, issue));
            String stored = jdbc.sql("SELECT code FROM referral_codes WHERE user_id = ?")
                    .param(owner).query(String.class).single();
            for (var result : results) {
                assertThat(result.get()).isEqualTo(stored);
            }
        }
    }

    private long register(String email, String code) throws Exception {
        String referral = code == null ? "" : ",\"referralCode\":\"" + code + "\"";
        var response = mvc.perform(withCsrf("/api/auth/register", new MockHttpSession())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"%s","password":"Password123"%s}
                                """.formatted(email, referral)))
                .andExpect(status().isCreated()).andReturn().getResponse();
        return JsonPath.parse(response.getContentAsString()).read("$.id", Long.class);
    }

    private MockHttpSession login(String email) throws Exception {
        var session = new MockHttpSession();
        mvc.perform(withCsrf("/api/auth/login", session).contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"%s","password":"Password123"}
                                """.formatted(email)))
                .andExpect(status().isOk());
        return session;
    }

    private ReferralController.Invitation issue(MockHttpSession session) throws Exception {
        var response = mvc.perform(withCsrf("/api/referrals/code", session))
                .andExpect(status().isOk()).andExpect(jsonPath("$.code").isNotEmpty())
                .andReturn().getResponse();
        var json = JsonPath.parse(response.getContentAsString());
        return new ReferralController.Invitation(json.read("$.code"), json.read("$.link"));
    }

    private MockHttpServletRequestBuilder withCsrf(String path, MockHttpSession session) throws Exception {
        var response = mvc.perform(get("/api/auth/csrf").session(session))
                .andExpect(status().isOk()).andReturn().getResponse();
        var json = JsonPath.parse(response.getContentAsString());
        return post(path).session(session).header(json.read("$.headerName"), json.<String>read("$.token"));
    }
}
