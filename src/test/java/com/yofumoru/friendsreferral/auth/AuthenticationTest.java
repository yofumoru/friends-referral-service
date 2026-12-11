package com.yofumoru.friendsreferral.auth;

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
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:authentication;MODE=PostgreSQL;DB_CLOSE_DELAY=-1"
                + ";INIT=CREATE DOMAIN IF NOT EXISTS TIMESTAMPTZ AS TIMESTAMP WITH TIME ZONE",
        "spring.datasource.username=sa",
        "spring.datasource.password="
})
@AutoConfigureMockMvc
@ActiveProfiles("demo")
class AuthenticationTest {

    private static final String EMAIL = "user@example.test";
    private static final String PASSWORD = "a-test-password";

    @Autowired private JdbcClient jdbc;
    @Autowired private PasswordEncoder passwords;
    @Autowired private MockMvc mvc;

    @BeforeEach
    void insertAccount() {
        jdbc.sql("DELETE FROM users").update();
        jdbc.sql("INSERT INTO users (email, password_hash) VALUES (:email, :hash)")
                .param("email", EMAIL)
                .param("hash", passwords.encode(PASSWORD))
                .update();
    }

    @Test
    void matchesSaltedPasswordHash() {
        String stored = jdbc.sql("SELECT password_hash FROM users WHERE email = :email")
                .param("email", EMAIL).query(String.class).single();
        assertThat(stored).isNotEqualTo(PASSWORD).isNotEqualTo(passwords.encode(PASSWORD));
        assertThat(passwords.matches(PASSWORD, stored)).isTrue();
        assertThat(passwords.matches("wrong", stored)).isFalse();
    }

    @Test
    void logsInAndAuthenticatesOnlyTheSameSession() throws Exception {
        var csrf = csrf(null);
        String originalSessionId = csrf.session().getId();
        long id = jdbc.sql("SELECT id FROM users WHERE email = :email")
                .param("email", EMAIL).query(Long.class).single();

        mvc.perform(post("/api/auth/login").session(csrf.session()).header(csrf.headerName(), csrf.token())
                        .with(request -> {
                            request.setRequestedSessionId(originalSessionId);
                            request.setRequestedSessionIdValid(true);
                            return request;
                        })
                        .contentType(MediaType.APPLICATION_JSON).content(credentials(EMAIL, PASSWORD)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(id))
                .andExpect(jsonPath("$.email").value(EMAIL))
                .andExpect(jsonPath("$.password").doesNotExist());
        assertThat(csrf.session().getId()).isNotEqualTo(originalSessionId);

        mvc.perform(get("/api/auth/me").session(csrf.session()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(id))
                .andExpect(jsonPath("$.email").value(EMAIL));
        mvc.perform(get("/api/auth/me")).andExpect(status().isUnauthorized());
    }

    @Test
    void rejectsWrongPasswordAndUnknownEmailWithTheSameResponse() throws Exception {
        var csrf = csrf(null);
        for (String email : new String[]{EMAIL, "unknown@example.test"}) {
            mvc.perform(post("/api/auth/login").session(csrf.session()).header(csrf.headerName(), csrf.token())
                            .contentType(MediaType.APPLICATION_JSON).content(credentials(email, "wrong")))
                    .andExpect(status().isUnauthorized())
                    .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                    .andExpect(jsonPath("$.code").value("UNAUTHORIZED"))
                    .andExpect(jsonPath("$.detail").value("Authentication is required for this request."));
        }
        mvc.perform(get("/api/auth/me").session(csrf.session())).andExpect(status().isUnauthorized());
    }

    @Test
    void deniesUnauthenticatedRequestsInProblemJson() throws Exception {
        mvc.perform(get("/api/auth/me"))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
        mvc.perform(get("/api/friends")).andExpect(status().isUnauthorized());
    }

    @Test
    void rejectsLoginWithoutCsrfAndInvalidLoginPayload() throws Exception {
        mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content(credentials(EMAIL, PASSWORD)))
                .andExpect(status().isForbidden())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));

        var csrf = csrf(null);
        mvc.perform(post("/api/auth/login").session(csrf.session()).header(csrf.headerName(), csrf.token())
                        .contentType(MediaType.APPLICATION_JSON).content(credentials("invalid", PASSWORD)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    }

    @Test
    void rotatesCsrfAfterLoginAndInvalidatesTheSessionOnLogout() throws Exception {
        var csrf = csrf(null);
        mvc.perform(post("/api/auth/login").session(csrf.session()).header(csrf.headerName(), csrf.token())
                        .contentType(MediaType.APPLICATION_JSON).content(credentials(EMAIL, PASSWORD)))
                .andExpect(status().isOk());
        mvc.perform(post("/api/auth/logout").session(csrf.session()).header(csrf.headerName(), csrf.token()))
                .andExpect(status().isForbidden());

        var current = csrf(csrf.session());
        mvc.perform(post("/api/auth/logout").session(current.session()).header(current.headerName(), current.token()))
                .andExpect(status().isNoContent());
        assertThat(current.session().isInvalid()).isTrue();
    }

    @Test
    void keepsTheDemoPublicWithItsOriginalResponseFormat() throws Exception {
        mvc.perform(get("/demo/index.html")).andExpect(status().isOk());
        mvc.perform(get("/api/demo/absent")).andExpect(status().isNotFound());
        mvc.perform(post("/api/demo/validate").contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"invalid"}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    }

    private CsrfSession csrf(MockHttpSession session) throws Exception {
        var request = get("/api/auth/csrf");
        if (session != null) {
            request.session(session);
        }
        MvcResult result = mvc.perform(request).andExpect(status().isOk()).andReturn();
        var json = JsonPath.parse(result.getResponse().getContentAsString());
        return new CsrfSession((MockHttpSession) result.getRequest().getSession(false),
                json.read("$.headerName"), json.read("$.token"));
    }

    private static String credentials(String email, String password) {
        return """
                {"email":"%s","password":"%s"}
                """.formatted(email, password);
    }

    private record CsrfSession(MockHttpSession session, String headerName, String token) {
    }
}
