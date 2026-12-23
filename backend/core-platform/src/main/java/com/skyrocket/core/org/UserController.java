package com.skyrocket.core.org;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.skyrocket.core.common.security.Actor;
import com.skyrocket.core.common.web.CursorPage;
import com.skyrocket.core.common.web.Languages;
import com.skyrocket.core.org.UserService.AccessRequest;
import com.skyrocket.core.org.UserService.CreateUserRequest;
import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import java.util.List;
import java.util.TreeSet;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Utilisateurs du locataire et leurs accès : organisation de rattachement, rôles, état (§3.4). */
@RestController
class UserController {

    static final String USERS = "/api/v1/users";

    private final UserService users;

    UserController(UserService users) {
        this.users = users;
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record UserView(
            String username,
            String firstName,
            String lastName,
            String email,
            boolean enabled,
            List<String> roles,
            String organization) {

        static UserView of(UserService.User user) {
            DirectoryUser identity = user.identity();
            return new UserView(identity.username(), identity.firstName(), identity.lastName(), identity.email(),
                    identity.enabled(), List.copyOf(new TreeSet<>(identity.roles())), user.organization());
        }
    }

    record CreatedUserView(UserView user, String temporaryPassword) {}

    @GetMapping(path = USERS, produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<CursorPage<UserView>> listUsers(
            @RequestParam(required = false) String cursor,
            @RequestParam(required = false) Integer limit,
            HttpServletRequest request) {
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_LANGUAGE, Languages.resolve(request))
                .body(OrganizationController.page(users.users(Actor.current()), UserView::of, cursor, limit, request));
    }

    @PostMapping(path = USERS, consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<CreatedUserView> createUser(@RequestBody CreateUserRequest body, HttpServletRequest request) {
        UserService.Created created = users.create(Actor.current(), body);
        return ResponseEntity.created(URI.create(USERS + "/" + created.user().identity().username() + "/access"))
                .cacheControl(CacheControl.noStore())
                .header(HttpHeaders.CONTENT_LANGUAGE, Languages.resolve(request))
                .body(new CreatedUserView(UserView.of(created.user()), created.temporaryPassword()));
    }

    @PutMapping(
            path = USERS + "/{username}/access",
            consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<UserView> updateUserAccess(
            @PathVariable String username, @RequestBody AccessRequest body, HttpServletRequest request) {
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_LANGUAGE, Languages.resolve(request))
                .body(UserView.of(users.updateAccess(Actor.current(), username, body)));
    }
}
