package com.skyrocket.core.support;

import com.skyrocket.core.org.DirectoryUser;
import com.skyrocket.core.org.IdentityDirectory;
import com.skyrocket.core.org.NewDirectoryUser;
import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.ErrorCode;
import com.skyrocket.kernel.error.LocalizedMessage;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Annuaire des identités des tests : utilisateurs en mémoire, par locataire. Le nom d'utilisateur est unique pour
 * tout l'annuaire, comme dans un domaine Keycloak.
 */
public class InMemoryIdentityDirectory implements IdentityDirectory {

    private record Entry(UUID tenant, DirectoryUser user) {}

    private final Map<String, Entry> users = new ConcurrentHashMap<>();

    /** Ajoute ou remplace un utilisateur. */
    public void put(UUID tenant, DirectoryUser user) {
        users.put(user.username(), new Entry(tenant, user));
    }

    @Override
    public List<DirectoryUser> users(UUID tenant) {
        return users.values().stream()
                .filter(entry -> entry.tenant().equals(tenant))
                .map(Entry::user)
                .sorted(Comparator.comparing(DirectoryUser::username))
                .toList();
    }

    @Override
    public Optional<DirectoryUser> user(UUID tenant, String username) {
        return Optional.ofNullable(users.get(username))
                .filter(entry -> entry.tenant().equals(tenant))
                .map(Entry::user);
    }

    @Override
    public String create(UUID tenant, NewDirectoryUser user) {
        DirectoryUser created = new DirectoryUser(
                user.username(), user.firstName(), user.lastName(), user.email(), true, Set.copyOf(user.roles()));
        if (users.putIfAbsent(user.username(), new Entry(tenant, created)) != null) {
            throw new BusinessException(ErrorCode.RESOURCE_ALREADY_EXISTS, LocalizedMessage.of(
                    "L'identifiant " + user.username() + " est déjà pris.", "Username " + user.username() + " is taken."));
        }
        return "Temporaire1234567";
    }

    @Override
    public void update(UUID tenant, String username, Set<String> roles, boolean enabled) {
        DirectoryUser current = user(tenant, username).orElseThrow();
        put(tenant, new DirectoryUser(username, current.firstName(), current.lastName(), current.email(), enabled,
                Set.copyOf(roles)));
    }
}
