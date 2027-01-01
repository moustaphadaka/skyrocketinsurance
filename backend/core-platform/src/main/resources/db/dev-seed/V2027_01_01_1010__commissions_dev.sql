-- Données de développement (profil dev uniquement) : barème de commission des trois produits de démonstration 0.1
-- (§4 rubrique « Distribution », §5.8, ADR-0050). Les taux dépendent de la catégorie fiscale de la garantie et du canal
-- du vendeur : agent général (GENERAL_AGENT) ou courtier (BROKER) ; l'agence et le point de vente du porteur vendent
-- sans commission. Ils restent sous les plafonds fictifs du pack GN 2026.1 (AUTO_RC 10 %, AUTO_DOMMAGES 20 %,
-- MRH 25 %). Valeurs fictives.
select set_config('app.tenant_id', '0193f6d0-0000-7000-8000-000000000001', true);

update product.product_version v
set definition = jsonb_set(v.definition, '{coverages}', (
        select jsonb_agg(coverage || jsonb_build_object('commissions', case coverage ->> 'taxCategory'
                    when 'AUTO_RC' then
                        '[{"channel": "GENERAL_AGENT", "percent": "8"}, {"channel": "BROKER", "percent": "10"}]'::jsonb
                    when 'AUTO_DOMMAGES' then
                        '[{"channel": "GENERAL_AGENT", "percent": "15"}, {"channel": "BROKER", "percent": "18"}]'::jsonb
                    else
                        '[{"channel": "GENERAL_AGENT", "percent": "18"}, {"channel": "BROKER", "percent": "20"}]'::jsonb
                    end) order by position)
        from jsonb_array_elements(v.definition -> 'coverages') with ordinality as c (coverage, position)))
from product.product p
where p.id = v.product_id and p.tenant_id = '0193f6d0-0000-7000-8000-000000000001'
  and p.code in ('AUTO-PART-GN', 'DEUX-TROIS-ROUES-GN', 'MRH-GN') and v.number = '0.1'
  and not (v.definition -> 'coverages' -> 0 ? 'commissions');

-- Règle d'acquisition des intermédiaires de démonstration, portée par leur délégation approuvée : l'agent général de
-- Kaloum acquiert ses commissions à l'émission, le cabinet Atlas à l'encaissement des quittances.
update org.delegation d
set commission = jsonb_build_object('acquisition', r.acquisition)
from (values ('AG-KALOUM', 'ISSUANCE'), ('CO-ATLAS', 'COLLECTION')) as r (holder, acquisition)
where d.tenant_id = '0193f6d0-0000-7000-8000-000000000001' and d.holder_type = 'ORGANIZATION'
  and d.holder = r.holder and d.status = 'APPROVED' and d.commission is null;
