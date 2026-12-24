-- Organisation de démonstration de SkyRocket Guinée (§3.3) : distributeur délégataire d'un assureur porteur fictif.
-- Les délégations et la convention ont des valeurs fictives, comme l'exemple du §3.5 ; elles sont en vigueur
-- depuis la date de signature de la convention. Les montants sont en francs guinéens, en chaîne décimale ; un
-- plafond absent signifie « sans limite ».
select set_config('app.tenant_id', '0193f6d0-0000-7000-8000-000000000001', true);

insert into org.legal_entity (tenant_id, code, name, country, currency, role) values
    ('0193f6d0-0000-7000-8000-000000000001', 'SKYROCKET-GN', 'SkyRocket Guinée', 'GN', 'GNF', 'DISTRIBUTOR'),
    ('0193f6d0-0000-7000-8000-000000000001', 'PORTEUR-GN', 'Assureur porteur Guinée (fictif)', 'GN', 'GNF', 'CARRIER');

insert into org.organization (tenant_id, legal_entity_id, code, name, kind)
select tenant_id, id, 'SIEGE', 'Siège de SkyRocket Guinée', 'HEAD_OFFICE' from org.legal_entity where code = 'SKYROCKET-GN'
union all
select tenant_id, id, 'PORTEUR-SIEGE', 'Siège de l''assureur porteur', 'HEAD_OFFICE' from org.legal_entity where code = 'PORTEUR-GN';

insert into org.organization (tenant_id, legal_entity_id, parent_id, code, name, kind)
select p.tenant_id, p.legal_entity_id, p.id, child.code, child.name, child.kind
from org.organization p
cross join (values
    ('DT', 'Direction Technique', 'DIRECTION'),
    ('DJ', 'Direction Juridique', 'DIRECTION'),
    ('DS', 'Direction des Sinistres', 'DIRECTION'),
    ('AG-KALOUM', 'Agence générale de Kaloum', 'GENERAL_AGENT'),
    ('CO-ATLAS', 'Cabinet de courtage Atlas', 'BROKER')
) as child (code, name, kind)
where p.code = 'SIEGE';

insert into org.organization (tenant_id, legal_entity_id, parent_id, code, name, kind)
select tenant_id, legal_entity_id, id, 'PV-MADINA', 'Point de vente de Madina', 'POINT_OF_SALE'
from org.organization where code = 'AG-KALOUM';

insert into org.user_account (tenant_id, username, organization_id)
select o.tenant_id, u.username, o.id
from (values
    ('dt', 'DT'), ('dj', 'DJ'), ('sinistres', 'DS'), ('adm', 'SIEGE'), ('adm2', 'SIEGE'), ('plateforme', 'SIEGE'),
    ('agent', 'AG-KALOUM'), ('courtier', 'CO-ATLAS'), ('porteur', 'PORTEUR-SIEGE')
) as u (username, organization)
join org.organization o on o.code = u.organization;

insert into org.delegation_agreement (tenant_id, code, reference, carrier_id, distributor_id, signed_on,
                                      commission_percent, remittance_days, bordereau_frequency)
select c.tenant_id, 'CONV-PORTEUR-GN', 'Convention de délégation de souscription et de gestion (fictive)', c.id, d.id,
       date '2026-12-01', 15, 30, 'MONTHLY'
from org.legal_entity c join org.legal_entity d on d.code = 'SKYROCKET-GN'
where c.code = 'PORTEUR-GN';

insert into org.delegation (tenant_id, holder_type, holder, valid_from, powers, status, proposed_by, proposed_at,
                            decided_by, decided_at)
select '0193f6d0-0000-7000-8000-000000000001', holder_type, holder, date '2026-12-01', powers::jsonb, 'APPROVED',
       'adm', timestamptz '2026-12-01 09:00:00+00', 'adm2', timestamptz '2026-12-01 10:00:00+00'
from (values
    ('AGREEMENT', 'CONV-PORTEUR-GN',
     '{"products": ["AUTO-PART-GN", "DEUX-TROIS-ROUES-GN", "MRH-GN"], "maxSumInsured": "500000000",
       "maxDiscountPercent": "15", "referralLevel": 2, "canIssue": true, "canCancel": true,
       "maxClaimPayment": "50000000"}'),
    ('ORGANIZATION', 'AG-KALOUM',
     '{"products": ["AUTO-PART-GN", "DEUX-TROIS-ROUES-GN", "MRH-GN"], "maxSumInsured": "300000000",
       "maxDiscountPercent": "10", "referralLevel": 1, "canIssue": true, "canCancel": false,
       "maxClaimPayment": "0"}'),
    ('ORGANIZATION', 'CO-ATLAS',
     '{"products": ["AUTO-PART-GN", "DEUX-TROIS-ROUES-GN"], "maxDiscountPercent": "0", "referralLevel": 0,
       "canIssue": false, "canCancel": false, "maxClaimPayment": "0"}'),
    ('USER', 'sinistres',
     '{"products": ["AUTO-PART-GN", "DEUX-TROIS-ROUES-GN", "MRH-GN"], "maxSumInsured": "0",
       "maxDiscountPercent": "0", "referralLevel": 0, "canIssue": false, "canCancel": false,
       "maxClaimPayment": "10000000"}')
) as d (holder_type, holder, powers);
