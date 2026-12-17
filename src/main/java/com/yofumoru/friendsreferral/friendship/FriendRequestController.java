package com.yofumoru.friendsreferral.friendship;

import java.util.List;

import com.yofumoru.friendsreferral.auth.AccountPrincipal;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/friend-requests")
class FriendRequestController {

    private final FriendRequestService requests;
    private final FriendRequestAcceptanceService acceptance;

    FriendRequestController(FriendRequestService requests, FriendRequestAcceptanceService acceptance) {
        this.requests = requests;
        this.acceptance = acceptance;
    }

    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    FriendRequestService.FriendRequest send(@Valid @RequestBody SendRequest body,
                                            @AuthenticationPrincipal AccountPrincipal account) {
        return requests.send(account.id(), body.recipientId());
    }

    @GetMapping("/incoming")
    List<FriendRequestService.FriendRequest> incoming(@AuthenticationPrincipal AccountPrincipal account) {
        return requests.incoming(account.id());
    }

    @PostMapping("/{id}/accept")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void accept(@PathVariable("id") @Positive long requestId,
                @AuthenticationPrincipal AccountPrincipal account) {
        acceptance.accept(requestId, account.id());
    }

    @PostMapping("/{id}/reject")
    Decision reject(@PathVariable("id") @Positive long requestId,
                @AuthenticationPrincipal AccountPrincipal account) {
        requests.reject(requestId, account.id());
        return new Decision("REJECTED");
    }

    record Decision(String status) {
    }

    record SendRequest(@NotNull @Positive Long recipientId) {
    }
}
