package com.yofumoru.friendsreferral;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Properties;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Restart checks use independently started application contexts and real PostgreSQL.
 * The seed/verify phases also support shutting down the entire DB container between runs.
 */
@EnabledIfEnvironmentVariable(named = "POSTGRES_TESTS", matches = "true")
class PostgresPersistenceTest {
    private static final Path SNAPSHOT = Path.of("target", "postgres-persistence.properties");

    @Test
    void committedDataSurvivesRestart() throws Exception {
        switch (System.getProperty("postgres.persistence.phase", "restart")) {
            case "restart" -> restartApplication();
            case "seed" -> seedBeforeContainerRestart();
            case "verify" -> verifyAfterContainerRestart();
            default -> throw new IllegalArgumentException("Expected restart, seed or verify phase");
        }
    }

    private void restartApplication() throws Exception {
        String prefix = freshPrefix();
        Properties before;
        try (var first = startApplication()) {
            before = createData(first, prefix);
        }
        // First server, application context and connection pool have all closed.
        try (var second = startApplication()) {
            verifyData(second, before);
            PostgresTestDatabase.clean(second.getBean(JdbcClient.class), prefix);
        }
    }

    private void seedBeforeContainerRestart() throws Exception {
        if (Files.exists(SNAPSHOT)) {
            throw new IllegalStateException("A previous snapshot exists. Run the verify phase or inspect it first: " + SNAPSHOT);
        }
        Properties before;
        try (var first = startApplication()) {
            before = createData(first, freshPrefix());
        }
        Files.createDirectories(SNAPSHOT.getParent());
        try (var output = Files.newOutputStream(SNAPSHOT)) {
            before.store(output, "PostgreSQL restart snapshot");
        }
    }

    private void verifyAfterContainerRestart() throws Exception {
        Properties before = new Properties();
        try (var input = Files.newInputStream(SNAPSHOT)) { before.load(input); }
        try (var restarted = startApplication()) {
            verifyData(restarted, before);
            PostgresTestDatabase.clean(restarted.getBean(JdbcClient.class), before.getProperty("prefix"));
        }
        Files.delete(SNAPSHOT);
    }

    private ConfigurableApplicationContext startApplication() {
        return new SpringApplicationBuilder(FriendsReferralApplication.class).run(
                "--server.port=0",
                "--spring.datasource.url=" + PostgresTestDatabase.url(),
                "--spring.datasource.username=" + PostgresTestDatabase.USER,
                "--spring.datasource.password=" + PostgresTestDatabase.PASSWORD,
                "--spring.main.banner-mode=off");
    }

    private RestApiTestClient client(ConfigurableApplicationContext app) {
        return new RestApiTestClient(MockMvcBuilders.webAppContextSetup((WebApplicationContext) app)
                .apply(springSecurity()).build());
    }

    private Properties createData(ConfigurableApplicationContext app, String prefix) throws Exception {
        var jdbc = app.getBean(JdbcClient.class);
        PostgresTestDatabase.requireDedicatedDatabase(jdbc);
        var api = client(app);
        String ivanEmail = prefix + "ivan@example.test", alexEmail = prefix + "alex@example.test";
        long inviter = api.register(ivanEmail, null);
        var sender = api.login(ivanEmail, inviter);
        var invitation = api.invitation(sender);
        long invitee = api.register(alexEmail, invitation.codeFromLink());
        var recipient = api.login(alexEmail, invitee);
        long request = api.sendRequest(sender, invitee);
        api.accept(recipient, request).andExpect(status().isNoContent());
        api.invited(sender, new RestApiTestClient.InvitedUser(invitee, alexEmail));
        api.friends(sender, invitee, alexEmail);
        api.friends(recipient, inviter, ivanEmail);

        var snapshot = snapshot(jdbc, prefix, inviter, invitee, request);
        assertThat(snapshot.getProperty("invitation")).isNotBlank();
        assertThat(snapshot.getProperty("request")).contains("ACCEPTED");
        assertThat(snapshot.getProperty("friendship")).isNotBlank();
        return snapshot;
    }

    private void verifyData(ConfigurableApplicationContext app, Properties before) throws Exception {
        var jdbc = app.getBean(JdbcClient.class);
        PostgresTestDatabase.requireDedicatedDatabase(jdbc);
        long inviter = Long.parseLong(before.getProperty("inviterId"));
        long invitee = Long.parseLong(before.getProperty("inviteeId"));
        long request = Long.parseLong(before.getProperty("requestId"));
        // Compare IDs, values, statuses, timestamps and password hashes in all five tables.
        assertThat(snapshot(jdbc, before.getProperty("prefix"), inviter, invitee, request)).isEqualTo(before);
        // A newly started application must serve the same persisted state through HTTP.
        var api = client(app);
        String ivanEmail = before.getProperty("prefix") + "ivan@example.test";
        String alexEmail = before.getProperty("prefix") + "alex@example.test";
        var sender = api.login(ivanEmail, inviter);
        var recipient = api.login(alexEmail, invitee);
        assertThat(api.invitation(sender).code()).isEqualTo(before.getProperty("codeValue"));
        api.invited(sender, new RestApiTestClient.InvitedUser(invitee, alexEmail));
        api.emptyIncoming(recipient);
        api.friends(sender, invitee, alexEmail);
        api.friends(recipient, inviter, ivanEmail);
        assertThat(snapshot(jdbc, before.getProperty("prefix"), inviter, invitee, request)).isEqualTo(before);
        var passwords = app.getBean(PasswordEncoder.class);
        for (long userId : new long[]{inviter, invitee}) {
            String hash = jdbc.sql("SELECT password_hash FROM users WHERE id = ?")
                    .param(userId).query(String.class).single();
            assertThat(passwords.matches(RestApiTestClient.PASSWORD, hash)).isTrue();
        }
    }

    private Properties snapshot(JdbcClient jdbc, String prefix, long inviter, long invitee, long request) {
        var result = new Properties();
        result.setProperty("prefix", prefix);
        result.setProperty("inviterId", Long.toString(inviter));
        result.setProperty("inviteeId", Long.toString(invitee));
        result.setProperty("requestId", Long.toString(request));
        result.setProperty("inviter", row(jdbc, "SELECT id, email, password_hash, created_at FROM users WHERE id = ?", inviter));
        result.setProperty("invitee", row(jdbc, "SELECT id, email, password_hash, created_at FROM users WHERE id = ?", invitee));
        result.setProperty("codeValue", jdbc.sql("SELECT code FROM referral_codes WHERE user_id = ?")
                .param(inviter).query(String.class).single());
        result.setProperty("code", row(jdbc, "SELECT code, user_id FROM referral_codes WHERE user_id = ?", inviter));
        result.setProperty("invitation", row(jdbc,
                "SELECT inviter_id, invitee_id, created_at FROM referral_invitations WHERE invitee_id = ?", invitee));
        result.setProperty("request", row(jdbc,
                "SELECT id, sender_id, recipient_id, status, created_at FROM friend_requests WHERE id = ?", request));
        result.setProperty("friendship", row(jdbc,
                "SELECT user_low_id, user_high_id, created_at FROM friendships WHERE user_low_id = ? AND user_high_id = ?",
                Math.min(inviter, invitee), Math.max(inviter, invitee)));
        return result;
    }

    private String row(JdbcClient jdbc, String sql, Object... args) {
        return jdbc.sql(sql).params(args).query((rs, index) -> serializeRow(rs)).single();
    }

    private String serializeRow(ResultSet rs) throws SQLException {
        var parts = new java.util.ArrayList<String>();
        for (int i = 1; i <= rs.getMetaData().getColumnCount(); i++) parts.add(rs.getString(i));
        return String.join("|", parts);
    }

    private String freshPrefix() { return "integration-" + UUID.randomUUID() + "-"; }
}
