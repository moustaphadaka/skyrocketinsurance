package com.skyrocket.core.docai;

import static org.assertj.core.api.Assertions.assertThat;

import com.skyrocket.core.docai.claude.ClaudeDocumentUnderstanding;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/** Choix du lecteur des pièces par {@code skyrocket.docai.provider}. */
class DocaiConfigurationTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(DocaiConfiguration.class);

    @Test
    void sans_lecteur_chaque_lecture_echoue() {
        runner.run(context -> assertThat(context).getBean(DocumentUnderstandingPort.class)
                .isInstanceOf(UnavailableDocumentUnderstanding.class));
    }

    @Test
    void le_lecteur_claude_exige_une_cle_au_demarrage() {
        runner.withPropertyValues("skyrocket.docai.provider=claude", "skyrocket.docai.claude.api-key=")
                .run(context -> assertThat(context).hasFailed().getFailure()
                        .rootCause().hasMessageContaining("skyrocket.docai.claude.api-key est requis"));
    }

    @Test
    void le_lecteur_claude_avec_une_cle() {
        runner.withPropertyValues("skyrocket.docai.provider=claude", "skyrocket.docai.claude.api-key=cle-de-test")
                .run(context -> assertThat(context).getBean(DocumentUnderstandingPort.class)
                        .isInstanceOf(ClaudeDocumentUnderstanding.class));
    }
}
