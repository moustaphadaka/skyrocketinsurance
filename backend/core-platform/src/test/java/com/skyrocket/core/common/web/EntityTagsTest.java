package com.skyrocket.core.common.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNoException;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.ErrorCode;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

class EntityTagsTest {

    static final String SELF = "/api/v1/product-studio/products/AUTO-PART-GN/versions/1.0";

    static MockHttpServletRequest withIfMatch(String value) {
        var request = new MockHttpServletRequest("PUT", SELF);
        if (value != null) {
            request.addHeader("If-Match", value);
        }
        return request;
    }

    @Test
    void l_etag_est_la_version_entre_guillemets() {
        assertThat(EntityTags.of(3)).isEqualTo("\"3\"");
    }

    @Test
    void sans_if_match_la_modification_est_refusee_en_428() {
        var error = catchThrowableOfType(
                BusinessException.class, () -> EntityTags.requireMatch(withIfMatch(null), 3, SELF));

        assertThat(error.code()).isEqualTo(ErrorCode.PRECONDITION_REQUIRED);
        assertThat(error.violations()).singleElement().satisfies(v -> assertThat(v.pointer())
                .isEqualTo("/headers/If-Match"));
    }

    @Test
    void un_if_match_perime_est_refuse_en_412_avec_une_piste_de_relecture() {
        var error = catchThrowableOfType(
                BusinessException.class, () -> EntityTags.requireMatch(withIfMatch("\"2\""), 3, SELF));

        assertThat(error.code()).isEqualTo(ErrorCode.PRECONDITION_FAILED);
        assertThat(error.remediation()).singleElement().satisfies(step -> {
            assertThat(step.action()).isEqualTo("reloadResource");
            assertThat(step.method()).isEqualTo("GET");
            assertThat(step.href()).isEqualTo(SELF);
            assertThat(step.description().in("en")).isNotBlank();
        });
    }

    @Test
    void accepte_l_etag_courant_fort_ou_faible() {
        assertThatNoException().isThrownBy(() -> EntityTags.requireMatch(withIfMatch("\"3\""), 3, SELF));
        assertThatNoException().isThrownBy(() -> EntityTags.requireMatch(withIfMatch("W/\"3\""), 3, SELF));
        assertThatNoException().isThrownBy(() -> EntityTags.requireMatch(withIfMatch("\"1\", \"3\""), 3, SELF));
    }

    @Test
    void un_if_match_illisible_est_un_etag_perime() {
        var error = catchThrowableOfType(
                BusinessException.class, () -> EntityTags.requireMatch(withIfMatch("abc"), 3, SELF));

        assertThat(error.code()).isEqualTo(ErrorCode.PRECONDITION_FAILED);
    }
}
