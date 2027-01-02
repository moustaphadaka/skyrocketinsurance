-- Règle d'acquisition des commissions dans la convention de distribution (§3.3, §5.8, ADR-0050) : la délégation
-- d'une organisation intermédiaire (agence, point de vente, agent général, courtier) dit quand ses commissions sont
-- acquises : à l'émission (ISSUANCE) ou à l'encaissement de la quittance (COLLECTION, règle par défaut sans délégation).
-- Colonne à part des pouvoirs : elle ne borne aucune action et ne relève pas du service « puis-je ? ».
alter table org.delegation
    add column commission jsonb check (commission is null
        or (jsonb_typeof(commission) = 'object' and commission ->> 'acquisition' in ('ISSUANCE', 'COLLECTION')));

comment on column org.delegation.commission is
    'Règle d''acquisition des commissions de l''organisation titulaire : {"acquisition": "ISSUANCE" | "COLLECTION"} ; nul sans règle (encaissement).';
