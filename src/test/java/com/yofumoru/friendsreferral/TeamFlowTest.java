package com.yofumoru.friendsreferral;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:teamflow;MODE=PostgreSQL;DB_CLOSE_DELAY=-1"
                + ";INIT=CREATE DOMAIN IF NOT EXISTS TIMESTAMPTZ AS TIMESTAMP WITH TIME ZONE",
        "spring.datasource.username=sa", "spring.datasource.password="
})
@AutoConfigureMockMvc
class TeamFlowTest {
    @Autowired MockMvc mvc;
    @Autowired JdbcClient jdbc;
    private RestApiTestClient api;

    @BeforeEach
    void setUp() {
        api = new RestApiTestClient(mvc);
        jdbc.sql("DELETE FROM friendships").update();
        jdbc.sql("DELETE FROM friend_requests").update();
        jdbc.sql("DELETE FROM referral_invitations").update();
        jdbc.sql("DELETE FROM referral_codes").update();
        jdbc.sql("DELETE FROM users").update();
    }

    @Test
    void invitationFriendshipAndDeletionPreserveHistory() throws Exception {
        String ivanEmail = "ivan@example.test", alexEmail = "alex@example.test";
        long ivan = api.register(ivanEmail, null);
        var ivanSession = api.login(ivanEmail, ivan);
        api.invited(ivanSession);
        var invitation = api.invitation(ivanSession);
        assertThat(api.invitation(ivanSession)).isEqualTo(invitation);

        long alex = api.register(alexEmail, invitation.codeFromLink());
        var alexSession = api.login(alexEmail, alex);
        assertThat(ivanSession.session()).isNotSameAs(alexSession.session());
        api.invited(ivanSession, new RestApiTestClient.InvitedUser(alex, alexEmail));
        api.invited(alexSession);
        api.emptyFriends(ivanSession);
        api.emptyFriends(alexSession);

        long request = api.sendRequest(ivanSession, alex);
        api.incoming(alexSession, request, ivan, alex);
        api.emptyIncoming(ivanSession);
        api.accept(alexSession, request).andExpect(status().isNoContent());
        api.emptyIncoming(alexSession);
        api.friends(ivanSession, alex, alexEmail);
        api.friends(alexSession, ivan, ivanEmail);

        api.deleteFriend(ivanSession, alex);
        api.emptyFriends(ivanSession);
        api.emptyFriends(alexSession);
        api.invited(ivanSession, new RestApiTestClient.InvitedUser(alex, alexEmail));
        api.invited(alexSession);
        assertThat(jdbc.sql("SELECT COUNT(*) FROM referral_invitations WHERE inviter_id = ? AND invitee_id = ?")
                .params(ivan, alex).query(Long.class).single()).isEqualTo(1L);
        assertThat(jdbc.sql("SELECT status FROM friend_requests WHERE id = ?")
                .param(request).query(String.class).single()).isEqualTo("ACCEPTED");
        assertThat(jdbc.sql("SELECT COUNT(*) FROM friendships").query(Long.class).single()).isZero();
        // Repeating acceptance of old history must not restore a removed friendship.
        api.accept(alexSession, request).andExpect(status().isNoContent());
        api.emptyFriends(ivanSession);
        api.emptyFriends(alexSession);
    }
}
