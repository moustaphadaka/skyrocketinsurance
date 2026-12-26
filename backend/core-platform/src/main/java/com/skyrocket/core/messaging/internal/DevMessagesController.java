package com.skyrocket.core.messaging.internal;

import java.util.List;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Lecture de la boîte de développement ({@code provider: memory} seulement) : hors de {@code /api/} et des contrats,
 * pour les parcours de bout en bout et les essais locaux.
 */
@RestController
public class DevMessagesController {

    private final MemoryMessageBox box;

    public DevMessagesController(MemoryMessageBox box) {
        this.box = box;
    }

    @GetMapping(path = "/dev/messages", produces = MediaType.APPLICATION_JSON_VALUE)
    List<MemoryMessageBox.StoredMessage> devMessages(@RequestParam String recipient) {
        return box.to(recipient);
    }
}
