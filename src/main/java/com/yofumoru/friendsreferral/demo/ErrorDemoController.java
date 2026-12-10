package com.yofumoru.friendsreferral.demo;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import org.springframework.context.annotation.Profile;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
@Profile("demo")
class ErrorDemoController {

    @PostMapping(path = "/api/demo/validate", consumes = MediaType.APPLICATION_JSON_VALUE)
    ValidationResult validate(@Valid @RequestBody EmailRequest request) {
        return new ValidationResult(true);
    }

    record EmailRequest(@NotBlank @Email @Size(max = 254) String email) {
    }

    record ValidationResult(boolean valid) {
    }
}
