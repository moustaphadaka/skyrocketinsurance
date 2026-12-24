package com.skyrocket.core.messaging;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.skyrocket.core.support.IntegrationTest;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;

class DevMessagesTest extends IntegrationTest {

    @Autowired
    OutboundMessages messages;

    @Autowired
    MockMvc mvc;

    @Test
    void la_boite_rend_les_messages_d_un_destinataire_du_plus_recent_au_plus_ancien() throws Exception {
        String recipient = "+22462" + String.valueOf(System.nanoTime()).substring(0, 7);
        messages.send(new OutboundMessage(MessageChannel.SMS, recipient, "premier", "TEST", UUID.randomUUID()));
        messages.send(new OutboundMessage(MessageChannel.SMS, "+224620000000", "autre", "TEST", UUID.randomUUID()));
        messages.send(new OutboundMessage(MessageChannel.WHATSAPP, recipient, "second", "TEST", UUID.randomUUID()));

        mvc.perform(get("/dev/messages").param("recipient", recipient))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].text").value("second"))
                .andExpect(jsonPath("$[0].channel").value("WHATSAPP"))
                .andExpect(jsonPath("$[0].recipient").value(recipient))
                .andExpect(jsonPath("$[0].sentAt").exists())
                .andExpect(jsonPath("$[1].text").value("premier"));
    }
}
