package com.skyrocket.kernel.id;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class IdsTest {

    @Test
    void genere_un_uuid_version_7_variante_ietf() {
        UUID id = Ids.newId();

        assertThat(id.version()).isEqualTo(7);
        assertThat(id.variant()).isEqualTo(2);
    }

    @Test
    void les_identifiants_successifs_sont_strictement_croissants() {
        List<UUID> ids = new ArrayList<>();
        for (int i = 0; i < 1_000; i++) {
            ids.add(Ids.newId());
        }

        for (int i = 1; i < ids.size(); i++) {
            // Ordre lexicographique de la forme textuelle = ordre de l'index B-tree de PostgreSQL.
            assertThat(ids.get(i).toString()).isGreaterThan(ids.get(i - 1).toString());
        }
    }
}
