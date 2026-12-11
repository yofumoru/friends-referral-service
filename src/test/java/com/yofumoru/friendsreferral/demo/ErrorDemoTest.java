package com.yofumoru.friendsreferral.demo;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(ErrorDemoController.class)
@AutoConfigureMockMvc(addFilters = false)
@ActiveProfiles("demo")
@Import(ErrorDemoConfiguration.class)
class ErrorDemoTest {

    @Autowired
    private MockMvc mvc;

    @Test
    void servesTheDemoPageAndItsAssets() throws Exception {
        mvc.perform(get("/"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/demo/index.html"));
        mvc.perform(get("/demo"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/demo/index.html"));
        mvc.perform(get("/demo/index.html"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.TEXT_HTML))
                .andExpect(content().string(containsString("demo.js")));
        mvc.perform(get("/demo/demo.js")).andExpect(status().isOk());
        mvc.perform(get("/demo/demo.css")).andExpect(status().isOk());
    }

    @Test
    void demoEndpointReturnsSuccessAndUsesTheCommonErrorFormat() throws Exception {
        mvc.perform(post("/api/demo/validate").contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"alex@example.test"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.valid").value(true));

        mvc.perform(post("/api/demo/validate").contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"invalid"}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.fieldErrors[0].field").value("email"));
    }
}
