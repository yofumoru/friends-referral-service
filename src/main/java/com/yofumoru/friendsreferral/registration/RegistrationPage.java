package com.yofumoru.friendsreferral.registration;

import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
class RegistrationPage {
    @GetMapping(value = "/register", produces = MediaType.TEXT_HTML_VALUE)
    Resource registrationPage() {
        return new ClassPathResource("error-demo/index.html");
    }
}
