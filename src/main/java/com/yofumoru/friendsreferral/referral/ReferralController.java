package com.yofumoru.friendsreferral.referral;

import java.util.List;

import com.yofumoru.friendsreferral.auth.AccountPrincipal;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.util.UriComponentsBuilder;

@RestController
@RequestMapping("/api/referrals")
class ReferralController {

    private final ReferralService referrals;
    private final String registrationUrl;

    ReferralController(ReferralService referrals,
            @Value("${referral.registration-url:http://127.0.0.1:8080/register}") String registrationUrl) {
        this.referrals = referrals;
        this.registrationUrl = registrationUrl;
    }

    @PostMapping("/code")
    Invitation invitation(@AuthenticationPrincipal AccountPrincipal account) {
        String code = referrals.getOrCreateCode(account.id());
        String link = UriComponentsBuilder.fromUriString(registrationUrl)
                .replaceQueryParam("ref", "{code}")
                .encode().buildAndExpand(code).toUriString();
        return new Invitation(code, link);
    }

    @GetMapping("/invited")
    List<ReferralService.Invitee> invited(@AuthenticationPrincipal AccountPrincipal account) {
        return referrals.invited(account.id());
    }

    record Invitation(String code, String link) {
    }
}
