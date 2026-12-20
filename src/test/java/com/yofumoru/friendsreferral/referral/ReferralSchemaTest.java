package com.yofumoru.friendsreferral.referral;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:referral-schema;MODE=PostgreSQL;DB_CLOSE_DELAY=-1"
                + ";INIT=CREATE DOMAIN IF NOT EXISTS TIMESTAMPTZ AS TIMESTAMP WITH TIME ZONE",
        "spring.datasource.username=sa",
        "spring.datasource.password="
})
class ReferralSchemaTest {

    @Autowired
    private JdbcClient jdbc;

    private long ownerId;
    private long secondUserId;
    private long thirdUserId;

    @BeforeEach
    void prepareData() {
        jdbc.sql("DELETE FROM friendships").update();
        jdbc.sql("DELETE FROM friend_requests").update();
        jdbc.sql("DELETE FROM referral_invitations").update();
        jdbc.sql("DELETE FROM referral_codes").update();
        jdbc.sql("DELETE FROM users").update();
        jdbc.sql("""
                INSERT INTO users (email, password_hash)
                VALUES ('owner@example.test', 'unused'),
                       ('second@example.test', 'unused'),
                       ('third@example.test', 'unused')
                """).update();
        ownerId = userId("owner@example.test");
        secondUserId = userId("second@example.test");
        thirdUserId = userId("third@example.test");
    }

    @Test
    void referralCodeMustBeNonBlankAndUniqueByCodeAndOwner() {
        jdbc.sql("INSERT INTO referral_codes (code, user_id) VALUES ('ABC123', :userId)")
                .param("userId", ownerId)
                .update();

        assertThatThrownBy(() -> jdbc.sql("INSERT INTO referral_codes (code, user_id) VALUES ('XYZ789', :userId)")
                .param("userId", ownerId)
                .update()).isInstanceOf(DataIntegrityViolationException.class);

        assertThatThrownBy(() -> jdbc.sql("INSERT INTO referral_codes (code, user_id) VALUES ('ABC123', :userId)")
                .param("userId", secondUserId)
                .update()).isInstanceOf(DataIntegrityViolationException.class);

        assertThatThrownBy(() -> jdbc.sql("INSERT INTO referral_codes (code, user_id) VALUES ('', :userId)")
                .param("userId", secondUserId)
                .update()).isInstanceOf(DataIntegrityViolationException.class);

        assertThat(jdbc.sql("SELECT COUNT(*) FROM referral_codes").query(Integer.class).single()).isOne();
    }

    @Test
    void invitationHistoryAllowsOneInviterPerInviteeAndRejectsSelfInvitation() {
        jdbc.sql("INSERT INTO referral_invitations (inviter_id, invitee_id) VALUES (:inviter, :invitee)")
                .param("inviter", ownerId)
                .param("invitee", secondUserId)
                .update();

        assertThatThrownBy(() -> jdbc.sql(
                        "INSERT INTO referral_invitations (inviter_id, invitee_id) VALUES (:inviter, :invitee)")
                .param("inviter", thirdUserId)
                .param("invitee", secondUserId)
                .update()).isInstanceOf(DataIntegrityViolationException.class);

        assertThatThrownBy(() -> jdbc.sql(
                        "INSERT INTO referral_invitations (inviter_id, invitee_id) VALUES (:inviter, :invitee)")
                .param("inviter", thirdUserId)
                .param("invitee", thirdUserId)
                .update()).isInstanceOf(DataIntegrityViolationException.class);

        assertThatThrownBy(() -> jdbc.sql(
                        "INSERT INTO referral_invitations (inviter_id, invitee_id) VALUES (:inviter, :invitee)")
                .param("inviter", 999_999L)
                .param("invitee", thirdUserId)
                .update()).isInstanceOf(DataIntegrityViolationException.class);

        assertThat(jdbc.sql("SELECT COUNT(*) FROM referral_invitations").query(Integer.class).single()).isOne();
        assertThat(jdbc.sql("SELECT inviter_id FROM referral_invitations WHERE invitee_id = :invitee")
                .param("invitee", secondUserId)
                .query(Long.class)
                .single()).isEqualTo(ownerId);
    }

    private long userId(String email) {
        return jdbc.sql("SELECT id FROM users WHERE email = :email")
                .param("email", email)
                .query(Long.class)
                .single();
    }
}
