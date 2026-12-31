package com.skyrocket.core.org;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.skyrocket.core.common.security.Actor;
import com.skyrocket.core.common.web.Languages;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Instant;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * Code personnel de validation « au nom de » (ADR-0049) : état et définition pour l'administrateur connecté, remise à
 * zéro du code d'un autre administrateur. Le code ne revient jamais dans une réponse.
 */
@RestController
class AdminCodeController {

    private static final String ME = "/api/v1/me/validation-code";

    private final AdminCodeService codes;

    AdminCodeController(AdminCodeService codes) {
        this.codes = codes;
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record AdminCodeView(boolean defined, Instant lockedUntil, Instant updatedAt) {
        static AdminCodeView of(AdminCodeStatus status) {
            return new AdminCodeView(status.defined(), status.lockedUntil(), status.updatedAt());
        }
    }

    /** Corps de la définition ; son {@code toString} masque les codes. */
    record AdminCodeInput(String code, String currentCode) {
        @Override
        public String toString() {
            return "AdminCodeInput[code=***, currentCode=" + (currentCode == null ? "null" : "***") + "]";
        }
    }

    @GetMapping(path = ME, produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AdminCodeView> getMyValidationCode(HttpServletRequest request) {
        return view(codes.status(Actor.current()), request);
    }

    @PutMapping(path = ME, consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AdminCodeView> updateMyValidationCode(@RequestBody AdminCodeInput body, HttpServletRequest request) {
        return view(codes.define(Actor.current(), body.code(), body.currentCode()), request);
    }

    @DeleteMapping(path = "/api/v1/users/{username}/validation-code")
    ResponseEntity<Void> deleteUserValidationCode(@PathVariable String username) {
        codes.reset(Actor.current(), username);
        return ResponseEntity.noContent().build();
    }

    private static ResponseEntity<AdminCodeView> view(AdminCodeStatus status, HttpServletRequest request) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .header(HttpHeaders.CONTENT_LANGUAGE, Languages.resolve(request))
                .body(AdminCodeView.of(status));
    }
}
