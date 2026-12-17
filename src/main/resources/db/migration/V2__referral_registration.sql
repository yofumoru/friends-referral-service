CREATE TABLE referral_codes (
    code VARCHAR(128) PRIMARY KEY CHECK (TRIM(code) <> ''),
    user_id BIGINT NOT NULL UNIQUE REFERENCES users(id)
);

CREATE TABLE referral_invitations (
    invitee_id BIGINT PRIMARY KEY REFERENCES users(id),
    inviter_id BIGINT NOT NULL REFERENCES users(id),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CHECK (inviter_id <> invitee_id)
);

CREATE INDEX referral_invitations_by_inviter ON referral_invitations(inviter_id);
