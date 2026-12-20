package com.skyrocket.core.referential;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import com.skyrocket.core.support.IntegrationTest;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.transaction.annotation.Transactional;

/** Listes de codes communes (§11.5) : données initiales, filtres, remplacement sous révision. */
@Transactional
class ReferentialRepositoryTest extends IntegrationTest {

    @Autowired
    ReferentialRepository referentials;

    private List<CodeListItem> items(String list, String jurisdiction, String parent, boolean roots, String text) {
        return referentials.items(list, new ItemQuery(jurisdiction, parent, roots, text, 0, 500));
    }

    @Test
    void les_listes_initiales_sont_chargees() {
        assertThat(referentials.lists())
                .extracting(CodeList::code)
                .contains("ADMIN_DIVISION", "USAGE_CATEGORY", "VEHICLE_KIND", "VEHICLE_MAKE", "VEHICLE_MODEL",
                        "DOCUMENT_TYPE", "HOLIDAY");
        CodeList usages = referentials.list("USAGE_CATEGORY").orElseThrow();
        assertThat(usages.scopes())
                .extracting(Scope::jurisdiction, Scope::status)
                .containsExactly(tuple("GN", ValidationStatus.TO_VALIDATE));
        assertThat(referentials.list("VEHICLE_MODEL").orElseThrow().parentList()).isEqualTo("VEHICLE_MAKE");
        assertThat(referentials.list("HOLIDAY").orElseThrow().attributes())
                .extracting(Attribute::code, Attribute::type, Attribute::required)
                .containsExactly(tuple("date", AttributeType.DATE, true));
        assertThat(referentials.list("INCONNUE")).isEmpty();
    }

    @Test
    void le_decoupage_de_la_guinee_compte_8_regions_33_prefectures_et_5_communes_de_conakry() {
        List<CodeListItem> all = items("ADMIN_DIVISION", "GN", null, false, null);
        assertThat(all).hasSize(46);
        assertThat(items("ADMIN_DIVISION", "GN", null, true, null))
                .extracting(item -> item.label().fr())
                .containsExactly("Boké", "Conakry", "Faranah", "Kankan", "Kindia", "Labé", "Mamou", "Nzérékoré");
        assertThat(items("ADMIN_DIVISION", "GN", "R-CONAKRY", false, null))
                .extracting(CodeListItem::code)
                .containsExactly("C-KALOUM", "C-DIXINN", "C-MATAM", "C-RATOMA", "C-MATOTO");
        assertThat(all.stream().filter(item -> "PREFECTURE".equals(item.attributes().get("level")))).hasSize(33);
        assertThat(referentials.scope("ADMIN_DIVISION", "GN").orElseThrow().itemCount()).isEqualTo(46);
    }

    @Test
    void les_elements_se_filtrent_par_texte_sans_tenir_compte_des_accents_ni_de_la_casse() {
        assertThat(items("ADMIN_DIVISION", "GN", null, false, "NZERE"))
                .extracting(CodeListItem::code)
                .containsExactly("R-NZEREKORE", "P-NZEREKORE");
        assertThat(items("ADMIN_DIVISION", "GN", null, false, "guéck"))
                .extracting(CodeListItem::code)
                .containsExactly("P-GUECKEDOU");
    }

    @Test
    void la_pagination_suit_le_rang() {
        List<CodeListItem> first = referentials.items("ADMIN_DIVISION", new ItemQuery("GN", null, false, null, 0, 10));
        List<CodeListItem> next = referentials.items(
                "ADMIN_DIVISION", new ItemQuery("GN", null, false, null, first.getLast().rank(), 10));
        assertThat(first).hasSize(10);
        assertThat(next.getFirst().rank()).isGreaterThan(first.getLast().rank());
    }

    @Test
    void remplacer_les_elements_cree_la_portee_puis_incremente_la_revision() {
        List<CodeListItem> models = List.of(
                new CodeListItem("COROLLA", "*", "TOYOTA", new Labels("Corolla", "Corolla"),
                        Map.of("kind", "VP", "fiscalPower", 7), null, null, 1),
                new CodeListItem("HILUX", "*", "TOYOTA", new Labels("Hilux", "Hilux"), Map.of(), null, null, 2));
        assertThat(referentials.scope("VEHICLE_MODEL", "*")).isEmpty();

        long first = referentials.replace("VEHICLE_MODEL", "*", models, ValidationStatus.TO_VALIDATE, null, 0);
        long second = referentials.replace(
                "VEHICLE_MODEL", "*", models.subList(0, 1), ValidationStatus.VALIDATED, "Import test", first);

        assertThat(first).isEqualTo(1);
        assertThat(second).isEqualTo(2);
        Scope scope = referentials.scope("VEHICLE_MODEL", "*").orElseThrow();
        assertThat(scope.status()).isEqualTo(ValidationStatus.VALIDATED);
        assertThat(scope.itemCount()).isEqualTo(1);
        CodeListItem corolla = items("VEHICLE_MODEL", "*", "TOYOTA", false, null).getFirst();
        assertThat(corolla.attributes()).containsEntry("kind", "VP").containsEntry("fiscalPower", 7);
        assertThat(referentials.referencedParents("VEHICLE_MAKE", "*")).containsExactly("TOYOTA");
    }

    @Test
    void un_remplacement_sur_une_revision_perimee_echoue() {
        List<CodeListItem> regions = items("ADMIN_DIVISION", "GN", null, false, null);
        long revision = referentials.scope("ADMIN_DIVISION", "GN").orElseThrow().revision();

        assertThatThrownBy(() -> referentials.replace(
                        "ADMIN_DIVISION", "GN", regions, ValidationStatus.TO_VALIDATE, null, revision + 1))
                .isInstanceOf(OptimisticLockingFailureException.class);
        assertThatThrownBy(() -> referentials.replace(
                        "VEHICLE_MODEL", "*", List.of(), ValidationStatus.TO_VALIDATE, null, 3))
                .isInstanceOf(OptimisticLockingFailureException.class);
    }
}
