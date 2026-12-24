-- Données de développement (profil dev uniquement) : question facultative « Immatriculation » en tête de l'étape
-- Véhicule d'Auto Particulier Guinée 0.1 (ADR-0039). Sa réponse, de code immatriculation par convention, est la plaque
-- portée par l'attestation d'assurance et affichée par la vérification publique.
select set_config('app.tenant_id', '0193f6d0-0000-7000-8000-000000000001', true);

update product.product_version v
set definition = jsonb_insert(v.definition, '{questionnaire,questions,2}', $json$
{"code": "immatriculation", "step": "VEHICULE", "type": "TEXT", "required": false, "contractual": true,
 "maxLength": 20, "label": {"fr": "Immatriculation", "en": "Registration number"},
 "help": {"fr": "Numéro de la plaque, imprimé sur l’attestation d’assurance (par exemple RC-4521-AB).",
          "en": "Number plate, printed on the insurance certificate (for example RC-4521-AB)."}}
$json$::jsonb)
from product.product p
where p.id = v.product_id and p.tenant_id = '0193f6d0-0000-7000-8000-000000000001'
  and p.code = 'AUTO-PART-GN' and v.number = '0.1';
