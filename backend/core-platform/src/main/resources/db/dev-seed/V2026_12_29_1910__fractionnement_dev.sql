-- Données de développement (profil dev uniquement) : fractionnement de la prime d'Auto Particulier Guinée 0.1
-- (§3.6.3, §5.1, ADR-0045). La variable « fractionnement » choisit le paiement annuel (une quittance), semestriel
-- (deux quittances, majoration de 3 %) ou trimestriel (quatre quittances, majoration de 5 %) ; elle est demandée
-- dans les conditions de vente, après la remise. Le moteur et le contrôle n°8 demandent une valeur pour chaque
-- variable : la question est donc obligatoire, et les jeux de tests la saisissent à ANNUEL (primes inchangées).
-- Valeurs fictives.
select set_config('app.tenant_id', '0193f6d0-0000-7000-8000-000000000001', true);

update product.product_version v
set definition = jsonb_set(jsonb_set(jsonb_set(jsonb_set(
        v.definition,
        '{pricing,variables}', (v.definition #> '{pricing,variables}') || $json$
[{"code": "fractionnement", "label": {"fr": "Fractionnement", "en": "Instalments"}, "type": "TEXT",
  "values": ["ANNUEL", "SEMESTRIEL", "TRIMESTRIEL"]}]
$json$::jsonb),
        '{pricing,instalments}', $json$
{"variable": "fractionnement",
 "options": [{"value": "ANNUEL", "months": 12, "loading": "0"},
             {"value": "SEMESTRIEL", "months": 6, "loading": "3"},
             {"value": "TRIMESTRIEL", "months": 3, "loading": "5"}]}
$json$::jsonb),
        '{pricing,tests}', (select jsonb_agg(jsonb_set(test, '{inputs,fractionnement}', '"ANNUEL"'::jsonb) order by position)
                            from jsonb_array_elements(v.definition #> '{pricing,tests}') with ordinality as t (test, position))),
        '{questionnaire,questions}', (v.definition #> '{questionnaire,questions}') || $json$
[{"code": "fractionnement", "step": "CONDITIONS", "type": "LIST", "required": true, "contractual": false,
  "variable": "fractionnement", "label": {"fr": "Fractionnement", "en": "Instalments"},
  "help": {"fr": "Paiement en une fois, ou en deux ou quatre échéances majorées ; la première se paie avant l'émission.",
           "en": "One payment, or two or four instalments with a loading; the first is paid before issuance."},
  "options": [{"value": "ANNUEL", "label": {"fr": "Annuel (un paiement)", "en": "Annual (one payment)"}},
              {"value": "SEMESTRIEL", "label": {"fr": "Semestriel (2 échéances, +3 %)", "en": "Half-yearly (2 instalments, +3%)"}},
              {"value": "TRIMESTRIEL", "label": {"fr": "Trimestriel (4 échéances, +5 %)", "en": "Quarterly (4 instalments, +5%)"}}]}]
$json$::jsonb)
from product.product p
where p.id = v.product_id and p.tenant_id = '0193f6d0-0000-7000-8000-000000000001'
  and p.code = 'AUTO-PART-GN' and v.number = '0.1'
  and v.definition #> '{pricing,instalments}' is null
  and v.definition #> '{questionnaire,questions}' is not null;
