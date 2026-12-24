# Phase 2D — Questionnaire dynamique : plan d'implémentation

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** La version de produit porte un questionnaire (questions de besoin, de déclaration du risque et conditions de vente, regroupées en étapes, avec affichage conditionnel) qui couvre ses variables tarifaires ; le devis se saisit par ce questionnaire, et son émission archive le libellé exact de chaque question et sa réponse.

**Architecture:** Le questionnaire est une partie de la définition (`questionnaire`, à côté de `pricing`), lue par `DefinitionReader` et vérifiée par un dixième contrôle `QUESTIONNAIRE` (§4.5 n°8). Le port `ProductOffers` le transmet dans l'offre, avec les bornes des variables liées, et le module `product` fournit l'évaluation des conditions et le contrôle d'une réponse. Le module `quote` reçoit des `answers`, en déduit les `inputs` du moteur, rapporte les erreurs sous `/answers/<question>` et fige une déclaration à l'émission. Côté front, un paquet partagé `@skyrocket/questionnaire` (modèle, logique, formulaire) sert la souscription et l'aperçu mobile de l'atelier.

**Tech Stack:** Java 25, Spring Boot 4.2, Spring Modulith, Jackson 3, JdbcClient, Flyway, PostgreSQL 18 ; React 19, TanStack Query 5, MSW, vitest, pnpm/nx ; Playwright.

**Spec:** `docs/PLAN-DIRECTEUR.md` §4.2 « Questionnaire de déclaration du risque » et tableau des composants (« Questionnaire »), §4.5 n°8, §4.8 écran 4, §5.1 étapes 2 et 3, §2.x R6 (libellé exact et réponse archivés avec la version du questionnaire et l'horodatage) ; ADR-0031 (devis), ADR-0032 (règles).

## Global Constraints

- Build Maven (`./mvnw`), jamais Gradle. Flyway partage un seul historique de versions entre ses dossiers : migration `quote` en `V2026_12_24_1500`, données de dev en `V2026_12_24_1600`.
- Types de question au P0 : `TEXT`, `NUMBER`, `AMOUNT`, `DATE`, `LIST`, `BOOLEAN`. Photo, géolocalisation et signature sont reportées (pièces, parcours mobile hors-ligne) ; le préremplissage par les pièces aussi (IA documentaire).
- Nature d'une étape : `NEED` (devoir de conseil), `RISK` (déclaration du risque), `SALE` (conditions de vente : remise, durée, fractionnement).
- Conditions d'affichage structurées, sans CEL : toutes les conditions d'une question doivent tenir ; chacune porte sur une question posée avant elle, par une liste de valeurs (`values`) ou par des bornes (`minimum`, `maximum`). La même règle s'évalue en Java, en TypeScript et, plus tard, hors-ligne.
- Codes : étape `^[A-Z][A-Z0-9_]{0,39}$` ; question `^[a-z][A-Za-z0-9]{0,39}$` (comme une variable tarifaire) ; valeur d'option : texte de 1 à 100 caractères.
- Le questionnaire est facultatif au P0 : sans lui, la vente demande chaque variable comme aujourd'hui ; avec lui, le contrôle n°8 exige qu'il couvre chaque variable tarifaire.
- Une question liée à une variable (`variable`) est obligatoire, sans condition, et de type compatible : `NUMBER`/`AMOUNT` ↔ `NUMBER` (bornes héritées de la variable, pas de bornes propres) ; `LIST` ↔ `TEXT` à valeurs admises (mêmes valeurs, libellés propres) ; `TEXT` ↔ `TEXT` sans valeurs ; `BOOLEAN` ↔ `BOOLEAN`. `DATE` ne se lie pas.
- Pointeur d'une réponse : `/answers/<question>`. Messages en français et en anglais.
- Glisser-déposer reporté : l'éditeur ordonne par des boutons « Monter » et « Descendre », accessibles au clavier.

## Review Focus

1. Une question masquée par sa condition : sa réponse n'est ni enregistrée, ni envoyée au moteur, ni archivée ; une question dont la condition porte sur une question masquée est masquée aussi.
2. Une question obligatoire et posée, sans réponse, bloque la tarification avec `/answers/<code>` `REQUIRED` (toutes d'un coup), sans appeler le moteur ; un brouillon s'enregistre incomplet.
3. Une erreur du moteur ou de la remise sur une variable liée s'affiche sous sa question (`/answers/<question>`), jamais sous `/inputs/…` dès que la version a un questionnaire.
4. Une version sans questionnaire garde le formulaire par variables et le champ `inputs` de l'API ; son devis émis archive quand même une déclaration (libellés et valeurs des variables).
5. La déclaration archivée garde le libellé exact au moment de l'émission dans les deux langues ; l'API la rend dans la langue demandée ; une révision repart sans déclaration.

---

### Task 1: Questionnaire dans la définition et contrôle n°8

**Files:**
- Create : `product/studio/definition/{Questionnaire,QuestionnaireStep,StepPurpose,Question,QuestionType,QuestionOption,QuestionCondition}.java`, `product/studio/checks/QuestionnaireChecks.java`
- Modify : `product/studio/definition/ProductDefinition.java` (`Questionnaire questionnaire`, constructeur à cinq arguments conservé), `DefinitionReader.java` (lecture et écriture), `product/studio/checks/ProductChecks.java` (`QUESTIONNAIRE` après `TAXES_AND_FEES` ; `translations` étendu), `contracts/openapi/product-studio.yaml` (schéma `Questionnaire` dans `ProductDefinition`, contrôle `QUESTIONNAIRE` dans la description et les exemples), api-client (générés)
- Test : `DefinitionReaderTest`, `QuestionnaireChecksTest`, `ProductChecksTest`, `ContractConformanceTest`

**Interfaces:**
- `record Questionnaire(List<QuestionnaireStep> steps, List<Question> questions)` ; `record QuestionnaireStep(String code, LocalizedText title, StepPurpose purpose)` ; `enum StepPurpose { NEED, RISK, SALE }`.
- `record Question(String code, String step, QuestionType type, LocalizedText label, LocalizedText help, boolean required, boolean contractual, String variable, List<QuestionOption> options, BigDecimal minimum, BigDecimal maximum, Integer maxLength, List<QuestionCondition> showIf)` ; `enum QuestionType { TEXT, NUMBER, AMOUNT, DATE, LIST, BOOLEAN }` ; `record QuestionOption(String value, LocalizedText label)` ; `record QuestionCondition(String question, List<JsonNode> values, BigDecimal minimum, BigDecimal maximum)`.
- `Questionnaire.displayOrder()` : questions dans l'ordre des étapes, puis de la liste.
- JSON : `"questionnaire": {"steps": [{"code": "VEHICULE", "title": {"fr": "Le véhicule", "en": "The vehicle"}, "purpose": "RISK"}], "questions": [{"code": "antivolMarque", "step": "VEHICULE", "type": "TEXT", "label": {…}, "help": {…}, "required": true, "contractual": true, "maxLength": 100, "showIf": [{"question": "antivol", "values": [true]}]}]}`. `required` et `contractual` valent `false` par défaut ; `minimum`, `maximum` en chaînes décimales.
- Lecture (400 `VALIDATION_FAILED` sous le pointeur) : forme, types JSON, énumérations, motifs de codes, longueurs (libellé 200, aide 500), limites (20 étapes, 100 questions, 50 options, 10 conditions), `maxLength` de 1 à 1000.
- Constats `QUESTIONNAIRE` (aucun sans questionnaire) : code d'étape en double (`/questionnaire/steps/i/code`) ; étape sans question (`/questionnaire/steps/i`) ; code de question en double ; étape inconnue (`…/questions/i/step`) ; options absentes, en double ou hors `LIST` (`…/options`) ; bornes hors `NUMBER`/`AMOUNT`, minimum au-dessus du maximum, ou sur une question liée (`…/minimum`) ; `maxLength` hors `TEXT` ; variable inconnue, déjà liée, de type incompatible, valeurs différentes de celles de la variable (`…/variable`) ; question liée facultative (`…/required`) ou conditionnelle (`…/showIf`) ; variable tarifaire sans question (`/pricing/variables/i`) ; condition sur une question inconnue ou posée après (`…/showIf/k/question`) ; condition sans valeurs ni bornes, avec les deux, avec des bornes sur une question non numérique, des valeurs sur une question numérique, ou une valeur hors type ou hors options (`…/showIf/k`).
- `TRANSLATIONS` : titre d'étape, libellé et aide de question, libellé d'option, en français et en anglais.

- [ ] **Step 1:** tests : `le_questionnaire_se_lit_et_s_ecrit`, `un_questionnaire_mal_forme_est_refuse_sous_son_pointeur` (DefinitionReaderTest) ; `sans_questionnaire_le_controle_passe`, `le_questionnaire_couvre_chaque_variable_tarifaire`, `une_question_liee_a_le_type_et_les_valeurs_de_sa_variable`, `une_question_liee_est_obligatoire_et_toujours_posee`, `une_condition_porte_sur_une_question_posee_avant`, `une_condition_a_des_valeurs_ou_des_bornes_selon_le_type` (QuestionnaireChecksTest) ; `les_dix_controles_dans_l_ordre` et `les_libelles_du_questionnaire_sont_traduits` (ProductChecksTest).
- [ ] **Step 2:** échec attendu (symboles absents).
- [ ] **Step 3:** implémentation ; schéma OpenAPI ; `pnpm -s generate` dans l'api-client.
- [ ] **Step 4:** `./mvnw -B -q -pl core-platform test -Dtest='DefinitionReaderTest,QuestionnaireChecksTest,ProductChecksTest,Product*ApiTest,ContractConformanceTest'`, Spectral, `check-generated` : succès.
- [ ] **Step 5:** commit `feat(produit): questionnaire dans la définition et contrôle n°8`.

### Task 2: Questionnaire dans l'offre ; conditions et réponses

**Files:**
- Create : `product/QuestionnaireAnswers.java`
- Modify : `product/Offer.java` (`OfferQuestionnaire questionnaire`), `product/OfferView.java`, `product/studio/StudioProductOffers.java`, `contracts/openapi/catalog.yaml` (`ProductOffer.questionnaire`), api-client (générés, `types.ts`, `index.ts`, `testing.ts`)
- Test : `QuestionnaireAnswersTest`, `ProductOffersTest`, `ProductOfferApiTest`, `ContractConformanceTest`, api-client

**Interfaces:**
- `record OfferQuestionnaire(List<OfferStep> steps, List<OfferQuestion> questions)` (questions dans l'ordre d'affichage) ; `record OfferStep(String code, LocalizedText title, String purpose)` ; `record OfferQuestion(String code, String step, String type, LocalizedText label, LocalizedText help, boolean required, boolean contractual, String variable, List<OfferOption> options, BigDecimal minimum, BigDecimal maximum, Integer maxLength, List<OfferCondition> showIf)` ; une question `NUMBER`/`AMOUNT` liée porte les bornes de sa variable.
- `QuestionnaireAnswers.visible(OfferQuestionnaire, Map<String, JsonNode>) : List<OfferQuestion>` : dans l'ordre d'affichage ; une condition est fausse si la question visée est masquée ou sans réponse.
- `QuestionnaireAnswers.check(OfferQuestion, JsonNode, String pointer) : Optional<FieldViolation>` : `INVALID_TYPE` (nombre JSON, texte, booléen, date ISO), `INVALID_VALUE` (option inconnue), `OUT_OF_RANGE` (bornes), `TOO_LONG` (`maxLength`, 200 par défaut).
- JSON de l'offre : `questionnaire` absent sans questionnaire ; libellés dans la langue de la réponse comme le reste de l'offre ; `purpose`, `type`, `options[{value,label}]`, `showIf[{question, values?, minimum?, maximum?}]`.

- [ ] **Step 1:** tests : `une_question_conditionnelle_n_est_posee_que_si_sa_condition_tient`, `une_condition_sur_une_question_masquee_est_fausse`, `une_reponse_est_controlee_selon_son_type` (QuestionnaireAnswersTest) ; `l_offre_porte_le_questionnaire_et_les_bornes_des_variables_liees` (ProductOffersTest) ; `l_offre_publiee_expose_son_questionnaire` (ProductOfferApiTest) ; api-client : type et fixture.
- [ ] **Step 2:** échec attendu.
- [ ] **Step 3:** implémentation.
- [ ] **Step 4:** tests ciblés, Spectral, `check-generated`, typecheck et vitest de l'api-client : succès.
- [ ] **Step 5:** commit `feat(produit): questionnaire de l'offre, conditions et contrôle des réponses`.

### Task 3: Réponses et déclaration dans le service des devis

**Files:**
- Create : `backend/core-platform/src/main/resources/db/migration/quote/V2026_12_24_1500__questionnaire.sql`
- Modify : `quote/Quote.java`, `quote/QuoteInput.java`, `quote/QuoteRepository.java`, `quote/QuoteService.java`
- Test : `QuoteQuestionnaireTest` (locataire propre, produit avec questionnaire), `QuoteRepositoryTest`, `QuoteServiceTest`

**Interfaces:**
- Colonnes : `answers jsonb not null default '{}'`, `declaration jsonb`.
- `QuoteInput.answers : Map<String, JsonNode>` ; `Quote.answers`, `Quote.declaration : Declaration` ; `record Declaration(Instant declaredAt, List<DeclaredAnswer> answers)` ; `record DeclaredAnswer(String code, String purpose, LocalizedText label, JsonNode answer, LocalizedText answerLabel, boolean contractual)` (`answerLabel` : libellé de l'option d'une `LIST`).
- Création et modification, version avec questionnaire : `inputs` non vide ⇒ 400 `/inputs` `INVALID_VALUE` (« Cette version se déclare par son questionnaire : envoyez answers. ») ; code inconnu ⇒ `/answers/<code>` `UNKNOWN_FIELD` ; chaque réponse passe `QuestionnaireAnswers.check` ; les réponses des questions masquées sont retirées ; `inputs` = réponses des questions liées. Version sans questionnaire : `answers` non vide ⇒ 400 `/answers` `INVALID_VALUE`.
- Tarification, comparaison et émission : questions posées, obligatoires et sans réponse ⇒ 400 `VALIDATION_FAILED`, une violation `/answers/<code>` `REQUIRED` chacune, avant la remise et le moteur ; violations du moteur et de la remise sur `/inputs/<variable>` rapportées sous `/answers/<question liée>`.
- Émission : déclaration = questions posées et répondues, dans l'ordre d'affichage (nature de l'étape, libellé fr et en, réponse, libellé d'option, portée contractuelle), `declaredAt` = `issuedAt`. Sans questionnaire : les variables de l'offre (nature `SALE` pour une variable de remise, de durée ou de fractionnement, `RISK` sinon ; portée contractuelle pour `RISK`). Une révision copie les réponses, pas la déclaration.

- [ ] **Step 1:** tests : `les_reponses_alimentent_les_variables_liees`, `une_question_masquee_perd_sa_reponse`, `une_question_obligatoire_sans_reponse_bloque_la_tarification`, `un_brouillon_s_enregistre_incomplet`, `une_reponse_hors_bornes_est_refusee_sous_sa_question`, `une_erreur_du_moteur_s_affiche_sous_la_question_liee`, `les_variables_ne_se_saisissent_plus_directement`, `l_emission_archive_la_declaration`, `une_revision_repart_sans_declaration` (QuoteQuestionnaireTest) ; `sans_questionnaire_la_declaration_reprend_les_variables` (QuoteServiceTest) ; `les_reponses_et_la_declaration_se_relisent` (QuoteRepositoryTest).
- [ ] **Step 2:** échec attendu.
- [ ] **Step 3:** implémentation.
- [ ] **Step 4:** `-Dtest='Quote*Test,ModularityTest'` : succès.
- [ ] **Step 5:** commit `feat(quote): réponses au questionnaire et déclaration archivée à l'émission`.

### Task 4: Contrat et API des réponses ; client front

**Files:**
- Modify : `contracts/openapi/quote.yaml`, `quote/QuoteController.java`, `quote/QuoteViews.java`, `frontend/packages/api-client/src/{generated/quote.ts,types.ts,index.ts,testing.ts,client.test.ts}`
- Test : `QuoteApiTest`, `ContractConformanceTest`, api-client

**Interfaces:**
- `QuoteInput.answers` (objet, facultatif) ; `Quote.answers` (objet, obligatoire) ; `Quote.declaration` (facultatif) : `{declaredAt, answers: [{code, purpose: NEED|RISK|SALE, label, answer, answerLabel?, contractual}]}`, libellés dans la langue de la réponse.
- Descriptions : saisie par `answers` quand l'offre a un questionnaire, erreurs sous `/answers/<code>`.
- Exemples : `QuoteIssued` avec sa déclaration ; création par réponses.
- Client : types `QuoteDeclaration`, `QuoteDeclaredAnswer` ; `QuoteInput.answers`.

- [ ] **Step 1:** tests : `un_devis_se_declare_par_son_questionnaire` (création par réponses, tarification, émission, déclaration rendue en anglais avec `Accept-Language: en`), `une_reponse_invalide_rend_400_sous_answers` (QuoteApiTest) ; api-client `envoie_les_reponses_du_questionnaire`.
- [ ] **Step 2:** échec attendu.
- [ ] **Step 3:** implémentation.
- [ ] **Step 4:** tests ciblés, Spectral, `check-generated`, api-client : succès.
- [ ] **Step 5:** commit `feat(quote): contrat et API des réponses ; client front`.

### Task 5: Paquet partagé `@skyrocket/questionnaire`

**Files:**
- Create : `frontend/packages/questionnaire/{package.json,tsconfig.json,vitest.config.ts}`, `src/{index.ts,model.ts,logic.ts,QuestionnaireForm.tsx,resources.ts,questionnaire.css,logic.test.ts,questionnaire-form.test.tsx}`
- Test : `logic.test.ts`, `questionnaire-form.test.tsx`

**Interfaces:**
- `model.ts` (types structurels, libellés déjà traduits ; l'offre de l'api-client et l'aperçu de l'atelier s'y conforment) : `QuestionnaireModel {steps: StepModel[]; questions: QuestionModel[]}` ; `StepModel {code; title: string; purpose: 'NEED'|'RISK'|'SALE'}` ; `QuestionModel {code; step; type; label: string; help?: string; required; contractual; variable?; options: {value; label}[]; minimum?: string; maximum?: string; maxLength?: number; showIf: ConditionModel[]}` ; `ConditionModel {question; values?: (string|boolean)[]; minimum?: string; maximum?: string}` ; `AnswerValue = string | boolean` (`''` : sans réponse).
- `logic.ts` : `displayOrder(model)`, `visibleCodes(model, values): Set<string>`, `emptyValues(model)`, `parseDecimal(text)`, `answerError(question, value): AnswerError | undefined` (`{key, params}` : `number`, `date`, `between`, `atLeast`, `atMost`, `tooLong`), `answersPayload(model, values): {answers: Record<string, unknown>; errors: Map<string, AnswerError>}` (questions posées seulement, réponses vides omises, nombres convertis, erreurs sous `/answers/<code>`).
- `QuestionnaireForm({model, values, onChange(code, value), errors: ReadonlyMap<string,string>, currency?, disabled?})` : une `fieldset` par étape qui a une question posée (légende = titre, nature affichée : « Analyse du besoin », « Déclaration du risque », « Conditions de vente ») ; champ selon le type (`BOOLEAN` : boutons radio Oui/Non sans valeur par défaut ; `LIST` : liste avec « Choisir… » ; `AMOUNT` : devise en suffixe ; `DATE` : `type="date"`) ; aide et erreur reliées par `aria-describedby` ; erreur locale à la sortie du champ (`answerError`), celle des `errors` reçus prime ; mention « (facultatif) » et « Déclaration contractuelle ».
- `questionnaireResources` (fr, en) sous `questionnaire.*`, à fusionner dans les ressources de chaque microfrontend.

- [ ] **Step 1:** tests : `une_question_conditionnelle_apparait_quand_sa_condition_tient`, `une_condition_sur_une_question_masquee_est_fausse`, `les_reponses_masquees_ou_vides_ne_partent_pas`, `un_nombre_illisible_ou_hors_bornes_est_signale` (logic) ; `le_formulaire_regroupe_les_questions_par_etape`, `la_question_conditionnelle_apparait_quand_on_repond_oui`, `l_erreur_s_affiche_sous_sa_question_a_la_sortie_du_champ`, `la_liste_propose_les_libelles_des_options` (formulaire).
- [ ] **Step 2:** échec attendu.
- [ ] **Step 3:** implémentation ; `pnpm install`.
- [ ] **Step 4:** `pnpm -s --filter @skyrocket/questionnaire test` et typecheck ; `pnpm verify` : succès.
- [ ] **Step 5:** commit `feat(front): paquet partagé du questionnaire dynamique`.

### Task 6: Souscription : saisie par le questionnaire et déclaration archivée

**Files:**
- Create : `frontend/apps/mfe-subscription/src/quotes/DeclarationPanel.tsx`
- Modify : `package.json` (dépendance), `src/i18n.ts` (ressources du questionnaire, libellés de la déclaration), feuille de style d'entrée (import de `questionnaire.css`), `src/quotes/quote-form-state.ts` (`answers`), `src/quotes/QuoteForm.tsx`, `src/quotes/QuotePage.tsx`, `src/quotes/fixtures.ts`
- Test : `src/quotes/quote-questionnaire.test.tsx`, `quote-form-state.test.ts`

**Interfaces:**
- `QuoteDraft.answers : Record<string, AnswerValue>` ; `draftForOffer` garde les réponses du bon type ; `draftFromQuote` lit `quote.answers` ; `quoteInput` envoie `answers` (sans `inputs`) quand l'offre a un questionnaire.
- `QuoteForm` : `QuestionnaireForm` à la place du groupe des variables quand l'offre a un questionnaire ; erreurs du serveur `/answers/…` sous leur question.
- `DeclarationPanel({declaration, locale})` : section « Déclaration », « Déclarée le {{date}} », un groupe par nature, chaque question avec sa réponse (Oui/Non, montant, nombre, date, libellé d'option) et « Portée contractuelle » quand il le faut ; affiché sur la page du devis quand `quote.declaration` existe.

- [ ] **Step 1:** tests : `le_devis_se_saisit_par_le_questionnaire_de_l_offre` (corps POST avec `answers`), `la_question_conditionnelle_suit_la_reponse`, `l_erreur_du_serveur_s_affiche_sous_sa_question`, `le_devis_emis_montre_la_declaration_archivee` ; état : `quote_input_envoie_les_reponses_posees`.
- [ ] **Step 2:** échec attendu.
- [ ] **Step 3:** écrans.
- [ ] **Step 4:** succès ; `pnpm verify` ; budget.
- [ ] **Step 5:** commit `feat(souscription): saisie par le questionnaire et déclaration archivée`.

### Task 7: Atelier : onglet Questionnaire, aperçu mobile et éditeur

**Files:**
- Create : `frontend/apps/mfe-product-studio/src/studio/{QuestionnaireView.tsx,QuestionnaireEditor.tsx,questionnaire-state.ts}`
- Modify : `package.json`, `src/i18n.ts`, feuille de style, `src/studio/VersionPage.tsx` (onglet `questionnaire` après `pricing`), `src/studio/labels.ts` (contrôle `QUESTIONNAIRE`)
- Test : `src/studio/questionnaire.test.tsx`, `src/studio/questionnaire-state.test.ts`

**Interfaces:**
- `localizeQuestionnaire(questionnaire, locale, variables): QuestionnaireModel` : libellés dans la langue, bornes des variables liées.
- Lecture : sans questionnaire, « Cette version n'a pas de questionnaire : la vente demande chaque variable tarifaire. » ; sinon, par étape (titre, nature), un tableau des questions (Code, Libellé, Type, Variable, Obligatoire, Portée contractuelle, Condition) ; « Aperçu mobile » : `QuestionnaireForm` dans un cadre de 360 px, conditions actives.
- `questionnaire-state.ts` : `questionnaireFromVariables(pricing)` (étape `RISK` « Déclaration du risque » pour les variables, étape `SALE` « Conditions de vente » pour les variables de remise, durée et fractionnement ; une question liée par variable, `LIST` dont les options reprennent les valeurs) ; actions `addStep`, `updateStep`, `removeStep`, `moveStep`, `addQuestion`, `updateQuestion`, `removeQuestion`, `moveQuestion`.
- Éditeur (brouillon modifiable) : « Créer le questionnaire depuis les variables » sans questionnaire, « Modifier le questionnaire » sinon ; étapes (code, titre fr et en, nature) ; questions (code, étape, type, libellé et aide fr et en, variable liée, obligatoire, portée contractuelle, options pour `LIST`, bornes pour `NUMBER`/`AMOUNT`, longueur pour `TEXT`, « Poser seulement si » : une condition, question et valeurs ou bornes) ; « Monter », « Descendre », « Retirer » ; enregistrement par la définition entière sous `If-Match`, erreurs 400 sous leur champ.

- [ ] **Step 1:** tests : `l_onglet_questionnaire_liste_les_etapes_et_les_questions`, `sans_questionnaire_l_onglet_le_dit`, `l_apercu_mobile_applique_les_conditions`, `l_editeur_cree_le_questionnaire_depuis_les_variables_et_l_enregistre`, `l_editeur_ajoute_une_question_conditionnelle` ; état : `le_questionnaire_genere_couvre_chaque_variable`, `monter_et_descendre_une_question`.
- [ ] **Step 2:** échec attendu.
- [ ] **Step 3:** écrans.
- [ ] **Step 4:** succès ; `pnpm verify` ; budget.
- [ ] **Step 5:** commit `feat(atelier): questionnaire, aperçu mobile et éditeur`.

### Task 8: Données, parcours, ADR-0033, documentation

**Files:**
- Create : `backend/core-platform/src/main/resources/db/dev-seed/V2026_12_24_1600__questionnaire_dev.sql`, `docs/adr/0033-questionnaire-dynamique.md`
- Modify : `frontend/scripts/e2e-subscription.mjs`, `frontend/scripts/e2e-product-circuit.mjs`, `docs/adr/README.md`, `docs/PLAN-DIRECTEUR.md` (0.17), `docs/ETAT-AVANCEMENT.md`, `frontend/README.md`

**Interfaces:**
- Auto Particulier Guinée 0.1 : étapes `BESOIN` (NEED, « Votre besoin »), `VEHICULE` (RISK, « Le véhicule »), `CIRCULATION` (RISK, « Circulation et usage »), `CONDITIONS` (SALE, « Conditions de vente ») ; questions `usage` (LIST, besoin), `protectionVol` (BOOLEAN, besoin), `puissanceFiscale`, `energie` (« Essence », « Gazole »), `valeurVenale` (AMOUNT), `antivol`, `antivolMarque` (TEXT, posée si `antivol` vaut oui, contractuelle), `zone` (« Conakry », « Intérieur du pays »), `transportRemunere` (BOOLEAN, contractuelle), `remise` (aide : remise en pourcentage, valeur négative, dans la limite de la délégation). Libellés des questions liées identiques à ceux des variables.
- Parcours de la souscription : les devis existants répondent au besoin et à `transportRemunere` ; nouvelle étape : `agent` répond oui à l'antivol, « Marque et modèle de l'antivol » apparaît, la tarification sans réponse est refusée sous elle, puis acceptée ; le devis émis montre la déclaration (« Portée contractuelle »). L'erreur de remise se lit sous sa question.
- Parcours du produit : `dt` crée le questionnaire depuis les variables, l'enregistre, l'aperçu mobile s'affiche et le contrôle « Questionnaire » passe.
- ADR-0033 : questionnaire dans la définition, conditions structurées, liaison aux variables, contrôle n°8, réponses et déclaration archivée, paquet partagé ; reportés (types photo, géolocalisation, signature ; préremplissage ; glisser-déposer ; questionnaire obligatoire ; bibliothèque de questionnaires) ; options écartées.

- [ ] **Step 1:** données et parcours.
- [ ] **Step 2:** pile locale, les quatre parcours : succès.
- [ ] **Step 3:** ADR et documentation ; site de documentation.
- [ ] **Step 4:** commit `test(e2e): devis déclaré par questionnaire ; docs: ADR-0033`.

## Closing checks

- `cd backend && ./mvnw -B -q verify` : succès.
- `cd tools/spectral && npm run -s lint && npm test` : aucun constat.
- `cd frontend/packages/api-client && pnpm -s check-generated` : « Types d'API à jour. »
- `cd frontend && pnpm verify` puis `CHROMIUM_EXECUTABLE=/opt/pw-browsers/chromium pnpm budget` : succès.
- `cd tools/docs-site && npm run -s build` : succès.
