-- Données de développement (profil dev uniquement) : la responsabilité civile des versions 0.1 Auto et Deux et
-- trois-roues se termine par le tarif minimum RC du pack juridictionnel (§4.5 n°4, étape FLOOR de source
-- JURISDICTION_PACK), pour que les neuf contrôles passent avec le pack de développement GN 2026.1 (valeurs
-- fictives). La RC est le premier composant tarifaire de ces deux versions.
select set_config('app.tenant_id', '0193f6d0-0000-7000-8000-000000000001', true);

update product.product_version v
set definition = jsonb_set(
        v.definition,
        '{pricing,coverages,0,steps}',
        (v.definition #> '{pricing,coverages,0,steps}') || '[{"type": "FLOOR", "source": "JURISDICTION_PACK"}]'::jsonb)
from product.product p
where p.id = v.product_id and p.tenant_id = '0193f6d0-0000-7000-8000-000000000001'
  and p.code in ('AUTO-PART-GN', 'DEUX-TROIS-ROUES-GN') and v.number = '0.1'
  and v.definition #>> '{pricing,coverages,0,coverage}' = 'RC';
