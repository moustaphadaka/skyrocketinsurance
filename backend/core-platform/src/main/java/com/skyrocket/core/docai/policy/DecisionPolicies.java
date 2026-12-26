package com.skyrocket.core.docai.policy;

import com.skyrocket.core.docai.DocaiProperties;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.ResourcePatternResolver;
import org.springframework.stereotype.Component;

/**
 * Politiques de décision connues, lues au démarrage depuis {@code skyrocket.docai.policies.locations}. Le démarrage
 * échoue si une politique est invalide ou si un produit figure dans deux politiques.
 */
@Component
public class DecisionPolicies {

    private final Map<String, DecisionPolicy> byProduct;
    private final List<DecisionPolicy> all;

    @Autowired
    public DecisionPolicies(DocaiProperties properties, ResourcePatternResolver resolver) {
        this(load(properties.policies().locations(), resolver));
    }

    public DecisionPolicies(List<DecisionPolicy> policies) {
        Map<String, DecisionPolicy> map = new HashMap<>();
        for (DecisionPolicy policy : policies) {
            for (String product : policy.products()) {
                DecisionPolicy previous = map.putIfAbsent(product, policy);
                if (previous != null) {
                    throw new IllegalStateException("Le produit " + product + " figure dans les politiques "
                            + previous.code() + " et " + policy.code() + ".");
                }
            }
        }
        this.byProduct = Map.copyOf(map);
        this.all = List.copyOf(policies);
    }

    /** Politique d'un code et d'une version, absente si elle n'est plus chargée. */
    public Optional<DecisionPolicy> byCode(String code, String version) {
        return all.stream().filter(policy -> policy.code().equals(code) && policy.version().equals(version))
                .findFirst();
    }

    /** Politique du produit, absente si ses pièces ne sont pas exigées. */
    public Optional<DecisionPolicy> forProduct(String productCode) {
        return Optional.ofNullable(byProduct.get(productCode));
    }

    private static List<DecisionPolicy> load(List<String> locations, ResourcePatternResolver resolver) {
        List<DecisionPolicy> policies = new ArrayList<>();
        for (String location : locations) {
            Resource[] resources;
            try {
                resources = resolver.getResources(location);
            } catch (IOException e) {
                throw new UncheckedIOException("Emplacement de politiques illisible : " + location, e);
            }
            for (Resource resource : resources) {
                try (InputStream in = resource.getInputStream()) {
                    policies.add(DecisionPolicyReader.read(in));
                } catch (IOException e) {
                    throw new UncheckedIOException("Politique de décision illisible : " + resource, e);
                }
            }
        }
        return policies;
    }
}
