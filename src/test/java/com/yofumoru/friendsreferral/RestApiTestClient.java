package com.yofumoru.friendsreferral;

import java.util.List;
import java.util.Map;
import java.time.Instant;

import com.jayway.jsonpath.JsonPath;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.web.util.UriComponentsBuilder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** HTTP calls with a separate session and real CSRF token for each client. */
final class RestApiTestClient {
    static final String PASSWORD = "TestPassword123";
    private final MockMvc mvc;

    RestApiTestClient(MockMvc mvc) { this.mvc = mvc; }

    Session guest() throws Exception { return csrf(null); }

    long register(String email, String code) throws Exception {
        return id(register(guest(), email, code).andExpect(status().isCreated()).andReturn());
    }

    ResultActions register(Session guest, String email, String code) throws Exception {
        String body = "{\"email\":\"%s\",\"password\":\"%s\"%s}".formatted(email, PASSWORD,
                code == null ? "" : ",\"referralCode\":\"" + code + "\"");
        return mvc.perform(post("/api/auth/register").session(guest.session())
                .header(guest.header(), guest.token()).contentType(MediaType.APPLICATION_JSON).content(body));
    }

    Session login(String email, long userId) throws Exception {
        Session guest = guest();
        mvc.perform(post("/api/auth/login").session(guest.session()).header(guest.header(), guest.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"%s\",\"password\":\"%s\"}".formatted(email, PASSWORD)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.id").value(userId));
        return csrf(guest.session());
    }

    Invitation invitation(Session session) throws Exception {
        String result = mvc.perform(post("/api/referrals/code").session(session.session())
                        .header(session.header(), session.token()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.code").isString())
                .andExpect(jsonPath("$.link").isString())
                .andReturn().getResponse().getContentAsString();
        var json = JsonPath.parse(result);
        var invitation = new Invitation(json.read("$.code"), json.read("$.link"));
        assertThat(invitation.code()).isNotBlank();
        assertThat(invitation.codeFromLink()).isEqualTo(invitation.code());
        return invitation;
    }

    void invited(Session session, InvitedUser... expected) throws Exception {
        String result = mvc.perform(get("/api/referrals/invited").session(session.session()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(expected.length))
                .andReturn().getResponse().getContentAsString();
        List<Map<String, Object>> items = JsonPath.read(result, "$");
        List<InvitedUser> users = items.stream().map(item -> {
            assertThat(item.get("id")).isInstanceOf(Number.class);
            assertThat(item.get("email")).isInstanceOf(String.class);
            assertThat(item.get("invitedAt")).isInstanceOf(String.class);
            Instant.parse((String) item.get("invitedAt"));
            assertThat(item).doesNotContainKeys("password", "passwordHash");
            return new InvitedUser(((Number) item.get("id")).longValue(), (String) item.get("email"));
        }).toList();
        assertThat(users).containsExactlyInAnyOrder(expected);
    }

    ResultActions send(Session sender, long recipientId) throws Exception {
        return mvc.perform(post("/api/friend-requests").session(sender.session())
                .header(sender.header(), sender.token()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"recipientId\":" + recipientId + "}"));
    }

    long sendRequest(Session sender, long recipient) throws Exception {
        return id(send(sender, recipient).andExpect(status().isOk())
                .andExpect(jsonPath("$.recipientId").value(recipient))
                .andExpect(jsonPath("$.status").value("PENDING")).andReturn());
    }

    void incoming(Session recipient, long id, long sender, long recipientId) throws Exception {
        mvc.perform(get("/api/friend-requests/incoming").session(recipient.session()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].id").value(id))
                .andExpect(jsonPath("$[0].senderId").value(sender))
                .andExpect(jsonPath("$[0].recipientId").value(recipientId))
                .andExpect(jsonPath("$[0].status").value("PENDING"));
    }

    void emptyIncoming(Session recipient) throws Exception {
        mvc.perform(get("/api/friend-requests/incoming").session(recipient.session()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(0));
    }

    ResultActions accept(Session recipient, long requestId) throws Exception {
        return mvc.perform(post("/api/friend-requests/{id}/accept", requestId).session(recipient.session())
                .header(recipient.header(), recipient.token()));
    }

    void friends(Session session, long expectedId, String expectedEmail) throws Exception {
        mvc.perform(get("/api/friends").session(session.session()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].id").value(expectedId))
                .andExpect(jsonPath("$[0].email").value(expectedEmail));
    }

    void emptyFriends(Session session) throws Exception {
        mvc.perform(get("/api/friends").session(session.session()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(0));
    }

    void deleteFriend(Session session, long friendId) throws Exception {
        mvc.perform(delete("/api/friends/{id}", friendId).session(session.session())
                        .header(session.header(), session.token())).andExpect(status().isNoContent());
    }

    private Session csrf(MockHttpSession existing) throws Exception {
        var request = get("/api/auth/csrf");
        if (existing != null) request.session(existing);
        var result = mvc.perform(request).andExpect(status().isOk()).andReturn();
        var json = JsonPath.parse(result.getResponse().getContentAsString());
        return new Session((MockHttpSession) result.getRequest().getSession(false),
                json.read("$.headerName"), json.read("$.token"));
    }

    static long id(MvcResult result) throws Exception {
        return ((Number) JsonPath.read(result.getResponse().getContentAsString(), "$.id")).longValue();
    }

    record Session(MockHttpSession session, String header, String token) {}
    record InvitedUser(long id, String email) {}
    record Invitation(String code, String link) {
        String codeFromLink() {
            return UriComponentsBuilder.fromUriString(link).build().getQueryParams().getFirst("ref");
        }
    }
}
