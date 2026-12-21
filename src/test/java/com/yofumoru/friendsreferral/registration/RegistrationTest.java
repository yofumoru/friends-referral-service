package com.yofumoru.friendsreferral.registration;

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
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:registration;MODE=PostgreSQL;DB_CLOSE_DELAY=-1"
                + ";INIT=CREATE DOMAIN IF NOT EXISTS TIMESTAMPTZ AS TIMESTAMP WITH TIME ZONE",
        "spring.datasource.username=sa",
        "spring.datasource.password="
})
@AutoConfigureMockMvc
class RegistrationTest {

    private static final String PASSWORD = "RegistrationPass123";
    private static final String REFERRAL_CODE = "ABC123";

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private PasswordEncoder passwords;

    @Autowired
    private MockMvc mvc;

    private long inviterId;

    @BeforeEach
    void prepareData() {
        jdbc.sql("DELETE FROM friendships").update();
        jdbc.sql("DELETE FROM friend_requests").update();
        jdbc.sql("DELETE FROM referral_invitations").update();
        jdbc.sql("DELETE FROM referral_codes").update();
        jdbc.sql("DELETE FROM users").update();

        jdbc.sql("INSERT INTO users (email, password_hash) VALUES ('inviter@example.test', 'unused')").update();
        inviterId = jdbc.sql("SELECT id FROM users WHERE email = 'inviter@example.test'")
                .query(Long.class)
                .single();
        jdbc.sql("INSERT INTO referral_codes (code, user_id) VALUES (:code, :userId)")
                .param("code", REFERRAL_CODE)
                .param("userId", inviterId)
                .update();
    }

    @Test
    void registrationPageAndQueryCodeWorkWithoutDemoProfile() throws Exception {
        mvc.perform(get("/register").param("ref", REFERRAL_CODE))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("/ui/demo.js")));
        mvc.perform(get("/ui/demo.js")).andExpect(status().isOk());
        var session = csrf();
        var response = mvc.perform(post("/api/auth/register").param("ref", REFERRAL_CODE)
                        .session(session.session()).header(session.headerName(), session.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"link@example.test","password":"link-password"}
                                """))
                .andExpect(status().isCreated()).andReturn().getResponse();
        long id = JsonPath.parse(response.getContentAsString()).read("$.id", Long.class);
        assertThat(jdbc.sql("SELECT inviter_id FROM referral_invitations WHERE invitee_id = ?")
                .param(id).query(Long.class).single()).isEqualTo(inviterId);
    }

    @Test
    void rejectsAmbiguousEmptyOrUnknownLinksWithoutSavingAnAccount() throws Exception {
        int before = userCount();
        var session = csrf();
        for (String ref : new String[]{"", " ", "unknown", REFERRAL_CODE, REFERRAL_CODE + "&ref=other"}) {
            var request = post("/api/auth/register").session(session.session())
                    .header(session.headerName(), session.token()).contentType(MediaType.APPLICATION_JSON)
                    .param("ref", ref.split("&ref="));
            String code = ref.equals(REFERRAL_CODE) ? "other" : null;
            mvc.perform(request.content("""
                            {"email":"badlink@example.test","password":"test","referralCode":%s}
                            """.formatted(code == null ? "null" : "\"" + code + "\"")))
                    .andExpect(status().isBadRequest());
            assertThat(userCount()).isEqualTo(before);
        }
    }

    @Test
    void registersWithoutReferralAndReturnsOnlyTheNewUserId() throws Exception {
        CsrfSession csrf = csrf();

        MvcResult result = register(csrf, "new-user@example.test", PASSWORD, null)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").isNumber())
                .andExpect(jsonPath("$.password").doesNotExist())
                .andExpect(jsonPath("$.passwordHash").doesNotExist())
                .andReturn();

        long userId = JsonPath.parse(result.getResponse().getContentAsString()).read("$.id", Long.class);
        String passwordHash = jdbc.sql("SELECT password_hash FROM users WHERE id = :id")
                .param("id", userId)
                .query(String.class)
                .single();

        assertThat(passwordHash).isNotEqualTo(PASSWORD);
        assertThat(passwords.matches(PASSWORD, passwordHash)).isTrue();
        assertThat(invitationCount(userId)).isZero();
    }

    @Test
    void registersWithReferralCodeAndStoresInvitation() throws Exception {
        CsrfSession csrf = csrf();

        MvcResult result = register(csrf, "invited-user@example.test", PASSWORD, REFERRAL_CODE)
                .andExpect(status().isCreated())
                .andReturn();

        long inviteeId = JsonPath.parse(result.getResponse().getContentAsString()).read("$.id", Long.class);
        Long storedInviterId = jdbc.sql(
                        "SELECT inviter_id FROM referral_invitations WHERE invitee_id = :inviteeId")
                .param("inviteeId", inviteeId)
                .query(Long.class)
                .single();

        assertThat(storedInviterId).isEqualTo(inviterId);
    }

    @Test
    void rejectsUnknownReferralCodeAndRollsBackRegistration() throws Exception {
        CsrfSession csrf = csrf();
        int usersBefore = userCount();

        register(csrf, "unknown-code@example.test", PASSWORD, "DOES-NOT-EXIST")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("BAD_REQUEST"));

        assertThat(userCount()).isEqualTo(usersBefore);
        assertThat(jdbc.sql("SELECT COUNT(*) FROM users WHERE email = 'unknown-code@example.test'")
                .query(Integer.class)
                .single()).isZero();
        assertThat(jdbc.sql("SELECT COUNT(*) FROM referral_invitations").query(Integer.class).single()).isZero();
    }

    @Test
    void rejectsDuplicateEmailWithConflict() throws Exception {
        CsrfSession csrf = csrf();

        register(csrf, "duplicate@example.test", PASSWORD, null)
                .andExpect(status().isCreated());
        register(csrf, "duplicate@example.test", PASSWORD, null)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CONFLICT"));

        assertThat(jdbc.sql("SELECT COUNT(*) FROM users WHERE email = 'duplicate@example.test'")
                .query(Integer.class)
                .single()).isOne();
    }

    @Test
    void validatesEmailAndPasswordBeforeCallingRegistrationService() throws Exception {
        CsrfSession csrf = csrf();
        int usersBefore = userCount();

        mvc.perform(post("/api/auth/register")
                        .session(csrf.session())
                        .header(csrf.headerName(), csrf.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"not-an-email","password":""}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.fieldErrors").isArray());

        assertThat(userCount()).isEqualTo(usersBefore);
    }

    @Test
    void requiresCsrfTokenButDoesNotRequireAnAuthenticatedUser() throws Exception {
        mvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"csrf@example.test","password":"RegistrationPass123"}
                                """))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));

        assertThat(jdbc.sql("SELECT COUNT(*) FROM users WHERE email = 'csrf@example.test'")
                .query(Integer.class)
                .single()).isZero();

        // The successful guest registration test above uses a CSRF session but no login.
    }

    private ResultActions register(CsrfSession csrf, String email, String password, String referralCode)
            throws Exception {
        String referralField = referralCode == null ? "" : ",\"referralCode\":\"" + referralCode + "\"";
        String body = "{\"email\":\"" + email + "\",\"password\":\"" + password + "\"" + referralField + "}";
        return mvc.perform(post("/api/auth/register")
                .session(csrf.session())
                .header(csrf.headerName(), csrf.token())
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    private CsrfSession csrf() throws Exception {
        MvcResult result = mvc.perform(get("/api/auth/csrf")).andExpect(status().isOk()).andReturn();
        var json = JsonPath.parse(result.getResponse().getContentAsString());
        return new CsrfSession((MockHttpSession) result.getRequest().getSession(false),
                json.read("$.headerName"), json.read("$.token"));
    }

    private int userCount() {
        return jdbc.sql("SELECT COUNT(*) FROM users").query(Integer.class).single();
    }

    private int invitationCount(long inviteeId) {
        return jdbc.sql("SELECT COUNT(*) FROM referral_invitations WHERE invitee_id = :inviteeId")
                .param("inviteeId", inviteeId)
                .query(Integer.class)
                .single();
    }

    private record CsrfSession(MockHttpSession session, String headerName, String token) {
    }
}
