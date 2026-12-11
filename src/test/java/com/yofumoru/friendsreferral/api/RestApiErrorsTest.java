package com.yofumoru.friendsreferral.api;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = RestApiErrorsTest.TestController.class)
@AutoConfigureMockMvc(addFilters = false)
@Import(RestApiErrorsTest.TestController.class)
class RestApiErrorsTest {

    @Autowired
    private MockMvc mvc;

    @Test
    void reportsBodyValidationWithoutReturningRejectedValues() throws Exception {
        mvc.perform(post("/api/test/email").contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"invalid-example-value"}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.title").value("Bad Request"))
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.detail").value("Request validation failed."))
                .andExpect(jsonPath("$.instance").value("/api/test/email"))
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.fieldErrors[0].field").value("email"))
                .andExpect(jsonPath("$.fieldErrors[0].message").isString())
                .andExpect(content().string(not(containsString("invalid-example-value"))));
    }

    @Test
    void reportsMalformedJsonWithoutParserDetails() throws Exception {
        mvc.perform(post("/api/test/email").contentType(MediaType.APPLICATION_JSON).content("{"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST_BODY"))
                .andExpect(jsonPath("$.fieldErrors").doesNotExist())
                .andExpect(content().string(not(containsString("JsonParseException"))));
    }

    @Test
    void reportsMissingQueryParameter() throws Exception {
        mvc.perform(get("/api/test/lookup"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MISSING_PARAMETER"));
    }

    @Test
    void reportsInvalidPathParameterType() throws Exception {
        mvc.perform(get("/api/test/items/abc"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_PARAMETER"));
    }

    @Test
    void reportsPathParameterConstraintViolation() throws Exception {
        mvc.perform(get("/api/test/items/0"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.fieldErrors[0].field").value("id"));
    }

    @Test
    void reportsMissingResource() throws Exception {
        mvc.perform(get("/api/test/absent"))
                .andExpect(status().isNotFound())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.instance").value("/api/test/absent"))
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));
    }

    @Test
    void demoPageRequiresDemoProfile() throws Exception {
        mvc.perform(get("/"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));
        mvc.perform(get("/demo/index.html"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));
    }

    @Test
    void preservesAllowHeaderOnMethodError() throws Exception {
        mvc.perform(get("/api/test/email"))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(header().string(HttpHeaders.ALLOW, "POST"))
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("METHOD_NOT_ALLOWED"));
    }

    @Test
    void preservesSupportedTypesOnMediaTypeError() throws Exception {
        mvc.perform(post("/api/test/email").contentType(MediaType.TEXT_PLAIN).content("a@example.test"))
                .andExpect(status().isUnsupportedMediaType())
                .andExpect(header().string(HttpHeaders.ACCEPT, MediaType.APPLICATION_JSON_VALUE))
                .andExpect(jsonPath("$.code").value("UNSUPPORTED_MEDIA_TYPE"));
    }

    @Test
    void preservesAnExplicitConflictStatus() throws Exception {
        mvc.perform(get("/api/test/conflict"))
                .andExpect(status().isConflict())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.code").value("CONFLICT"));
    }

    @Test
    void reportsUnexpectedErrorsWithoutInternalDetails() throws Exception {
        mvc.perform(get("/api/test/failure"))
                .andExpect(status().isInternalServerError())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(500))
                .andExpect(jsonPath("$.code").value("INTERNAL_SERVER_ERROR"))
                .andExpect(jsonPath("$.detail").value("The server could not complete the request."))
                .andExpect(jsonPath("$.trace").doesNotExist())
                .andExpect(content().string(not(containsString("internal test message"))));
    }

    @RestController
    static class TestController {

        @PostMapping(path = "/api/test/email", consumes = MediaType.APPLICATION_JSON_VALUE)
        void email(@Valid @RequestBody EmailRequest request) {
        }

        @GetMapping("/api/test/lookup")
        String lookup(@RequestParam String name) {
            return name;
        }

        @GetMapping("/api/test/items/{id}")
        long item(@PathVariable @Positive long id) {
            return id;
        }

        @GetMapping("/api/test/conflict")
        void conflict() {
            throw new ResponseStatusException(HttpStatus.CONFLICT);
        }

        @GetMapping("/api/test/failure")
        void failure() {
            throw new IllegalStateException("internal test message");
        }

        record EmailRequest(@NotBlank @Email String email) {
        }
    }
}
