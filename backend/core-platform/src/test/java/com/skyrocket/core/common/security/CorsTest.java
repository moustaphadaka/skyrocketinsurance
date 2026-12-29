package com.skyrocket.core.common.security;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.skyrocket.core.support.IntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;

class CorsTest extends IntegrationTest {

    @Autowired
    MockMvc mvc;

    @Test
    void le_shell_peut_appeler_l_api_depuis_son_origine() throws Exception {
        mvc.perform(options("/api/v1/catalog/products")
                        .header("Origin", "http://localhost:3000")
                        .header("Access-Control-Request-Method", "GET")
                        .header("Access-Control-Request-Headers", "authorization,accept-language"))
                .andExpect(status().isOk())
                .andExpect(header().string("Access-Control-Allow-Origin", "http://localhost:3000"));
    }

    @Test
    void l_espace_client_peut_appeler_le_portail_depuis_son_origine() throws Exception {
        mvc.perform(options("/api/v1/portal/SKYROCKET/sign-in")
                        .header("Origin", "http://localhost:3006")
                        .header("Access-Control-Request-Method", "POST")
                        .header("Access-Control-Request-Headers", "content-type,accept-language"))
                .andExpect(status().isOk())
                .andExpect(header().string("Access-Control-Allow-Origin", "http://localhost:3006"));
        mvc.perform(options("/api/v1/portal/policies")
                        .header("Origin", "http://localhost:3006")
                        .header("Access-Control-Request-Method", "GET")
                        .header("Access-Control-Request-Headers", "authorization,accept-language"))
                .andExpect(status().isOk())
                .andExpect(header().string("Access-Control-Allow-Origin", "http://localhost:3006"));
    }

    @Test
    void une_origine_inconnue_est_refusee() throws Exception {
        mvc.perform(options("/api/v1/catalog/products")
                        .header("Origin", "https://site-malveillant.example")
                        .header("Access-Control-Request-Method", "GET"))
                .andExpect(status().isForbidden())
                .andExpect(header().doesNotExist("Access-Control-Allow-Origin"));
    }
}
