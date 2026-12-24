-- Données de développement (profil dev uniquement) : règles de souscription et remise commerciale d'Auto
-- Particulier Guinée 0.1 (§4.2, §3.6.3). La variable « remise » (de -25 à 0 %) est lue par une étape ADJUSTMENT
-- de la RC placée avant son plancher ; les jeux de tests la saisissent à 0 (primes inchangées). Trois règles :
-- renvoi de niveau 2 au-delà de 150 000 000 GNF de valeur vénale, exclusion au-delà de 40 CV, avertissement
-- sans antivol au-delà de 50 000 000 GNF. Le souscripteur du siège arbitre les renvois : sa délégation propre
-- (25 %, niveau 3) reste plafonnée par la convention du porteur (15 %, niveau 2). Valeurs fictives.
select set_config('app.tenant_id', '0193f6d0-0000-7000-8000-000000000001', true);

update product.product_version v
set definition = jsonb_set(jsonb_set(jsonb_set(jsonb_insert(
        v.definition,
        '{pricing,coverages,0,steps,3}', '{"type": "ADJUSTMENT", "variable": "remise"}'::jsonb),
        '{pricing,variables}', (v.definition #> '{pricing,variables}') || $json$
[{"code": "remise", "label": {"fr": "Remise commerciale (%)", "en": "Commercial discount (%)"}, "type": "NUMBER",
  "minimum": "-25", "maximum": "0"}]
$json$::jsonb),
        '{pricing,tests}', (select jsonb_agg(jsonb_set(test, '{inputs,remise}', '0'::jsonb) order by position)
                            from jsonb_array_elements(v.definition #> '{pricing,tests}') with ordinality as t (test, position))),
        '{pricing,rules}', $json$
[
  {"code": "VALEUR_ELEVEE", "effect": "REFERRAL", "level": 2, "condition": "valeurVenale > 150000000.0",
   "message": {"fr": "Valeur vénale supérieure à 150 000 000 GNF : arbitrage du siège.",
               "en": "Market value above GNF 150,000,000: head-office arbitration."}},
  {"code": "PUISSANCE_HORS_CIBLE", "effect": "EXCLUSION", "condition": "puissanceFiscale > 40.0",
   "message": {"fr": "Véhicule de plus de 40 CV : hors de la cible du produit.",
               "en": "Vehicle above 40 fiscal horsepower: outside the product's target."}},
  {"code": "SANS_ANTIVOL", "effect": "WARNING", "condition": "!antivol && valeurVenale > 50000000.0",
   "message": {"fr": "Véhicule de plus de 50 000 000 GNF sans antivol agréé : conseillez-en la pose.",
               "en": "Vehicle above GNF 50,000,000 without an approved anti-theft device: advise fitting one."}}
]
$json$::jsonb)
from product.product p
where p.id = v.product_id and p.tenant_id = '0193f6d0-0000-7000-8000-000000000001'
  and p.code = 'AUTO-PART-GN' and v.number = '0.1'
  and v.definition #>> '{pricing,coverages,0,coverage}' = 'RC'
  and v.definition #>> '{pricing,coverages,0,steps,3,type}' = 'FLOOR';

insert into org.user_account (tenant_id, username, organization_id)
select tenant_id, 'souscripteur', id from org.organization where code = 'SIEGE';

insert into org.delegation (tenant_id, holder_type, holder, valid_from, powers, status, proposed_by, proposed_at,
                            decided_by, decided_at)
values ('0193f6d0-0000-7000-8000-000000000001', 'USER', 'souscripteur', date '2026-12-01',
        '{"products": ["AUTO-PART-GN", "DEUX-TROIS-ROUES-GN", "MRH-GN"], "maxSumInsured": "500000000",
          "maxDiscountPercent": "25", "referralLevel": 3, "canIssue": true, "canCancel": true,
          "maxClaimPayment": "0"}'::jsonb,
        'APPROVED', 'adm', timestamptz '2026-12-01 09:00:00+00', 'adm2', timestamptz '2026-12-01 10:00:00+00');
