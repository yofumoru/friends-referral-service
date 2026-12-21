package com.yofumoru.friendsreferral.registration;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
class RegistrationController {

    private final RegistrationService registration;

    RegistrationController(RegistrationService registration) {
        this.registration = registration;
    }

    record Form(
            @NotBlank @Email @Size(max = 254) String email,
            @NotBlank @Size(max = 256) String password,
            @Size(max = 128) String referralCode) {
    }

    record Result(long id) {
    }

    @PostMapping(path = "/api/auth/register", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    Result register(@Valid @RequestBody Form form,
                    @RequestParam(name = "ref", required = false) String[] refs) {
        String code = form.referralCode();
        if (refs != null) {
            if (refs.length != 1 || refs[0].isBlank() || refs[0].length() > 128
                    || (code != null && !code.equals(refs[0]))) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid referral parameters");
            }
            code = refs[0];
        }
        long id = registration.register(form.email(), form.password(), code);
        return new Result(id);
    }
}
