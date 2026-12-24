package com.skyrocket.core.org;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Arbre des organisations : ordre d'affichage (profondeur d'abord, frères par code), niveaux et descendants. */
final class OrganizationTree {

    /** Organisation et son niveau dans l'arbre (0 pour une racine). */
    record Node(Organization organization, int depth) {}

    private final Map<String, Organization> byCode = new HashMap<>();
    private final Map<String, List<Organization>> children = new HashMap<>();
    private final List<Organization> roots = new ArrayList<>();

    OrganizationTree(List<Organization> organizations) {
        for (Organization organization : organizations) {
            byCode.put(organization.code(), organization);
        }
        for (Organization organization : organizations) {
            if (organization.parent() == null || !byCode.containsKey(organization.parent())) {
                roots.add(organization);
            } else {
                children.computeIfAbsent(organization.parent(), parent -> new ArrayList<>()).add(organization);
            }
        }
        Comparator<Organization> byCodeOrder = Comparator.comparing(Organization::code);
        roots.sort(byCodeOrder);
        children.values().forEach(list -> list.sort(byCodeOrder));
    }

    List<Node> ordered() {
        List<Node> nodes = new ArrayList<>();
        for (Organization root : roots) {
            visit(root, 0, nodes);
        }
        return nodes;
    }

    private void visit(Organization organization, int depth, List<Node> nodes) {
        nodes.add(new Node(organization, depth));
        for (Organization child : children.getOrDefault(organization.code(), List.of())) {
            visit(child, depth + 1, nodes);
        }
    }

    int depth(String code) {
        int depth = 0;
        Organization current = byCode.get(code);
        while (current != null && current.parent() != null && byCode.containsKey(current.parent()) && depth < byCode.size()) {
            current = byCode.get(current.parent());
            depth++;
        }
        return depth;
    }

    /** Vrai si {@code candidate} est {@code code} lui-même ou l'un de ses descendants. */
    boolean isSelfOrDescendant(String candidate, String code) {
        Organization current = byCode.get(candidate);
        for (int steps = 0; current != null && steps <= byCode.size(); steps++) {
            if (current.code().equals(code)) {
                return true;
            }
            current = current.parent() == null ? null : byCode.get(current.parent());
        }
        return false;
    }

    /** Ancêtres de {@code code}, du parent à la racine. */
    /** L'organisation puis ses ancêtres, jusqu'à la racine, par code. */
    List<String> selfAndAncestors(String code) {
        List<String> codes = new ArrayList<>();
        codes.add(code);
        ancestors(code).forEach(organization -> codes.add(organization.code()));
        return codes;
    }

    List<Organization> ancestors(String code) {
        List<Organization> ancestors = new ArrayList<>();
        Organization current = byCode.get(code);
        while (current != null && current.parent() != null && ancestors.size() < byCode.size()) {
            current = byCode.get(current.parent());
            if (current != null) {
                ancestors.add(current);
            }
        }
        return ancestors;
    }

    boolean hasOpenChildren(String code) {
        return children.getOrDefault(code, List.of()).stream()
                .anyMatch(child -> child.status() == OrganizationStatus.ACTIVE);
    }
}
