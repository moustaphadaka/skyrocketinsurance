-- Atelier de l'usine à produits (§4.2, §4.4) : définition de chaque version, auteurs, visas rattachés à
-- l'empreinte de la définition, et unicité de la version ouverte d'un produit.
alter table product.product
    add column third_party_carrier boolean not null default true,
    add column currency            text    not null default 'GNF' check (currency in ('GNF', 'XOF', 'USD', 'EUR'));

comment on column product.product.third_party_carrier is
    'Vrai si le risque est porté par un assureur tiers, dont le visa est requis avant la publication.';

alter table product.product_version
    add column definition            jsonb       not null default '{}' check (jsonb_typeof(definition) = 'object'),
    add column fingerprint           text        check (fingerprint ~ '^[0-9a-f]{64}$'),
    add column created_by            text,
    add column created_by_name       text,
    add column submitted_by          text,
    add column legal_approved_by     text,
    add column legal_approved_by_name text,
    add column legal_approved_at     timestamptz,
    add column legal_fingerprint     text        check (legal_fingerprint ~ '^[0-9a-f]{64}$'),
    add column carrier_approved_by   text,
    add column carrier_approved_by_name text,
    add column carrier_approved_at   timestamptz,
    add column carrier_fingerprint   text        check (carrier_fingerprint ~ '^[0-9a-f]{64}$'),
    add column status_changed_at     timestamptz not null default now();

comment on column product.product_version.definition is
    'Définition de la version (formules, garanties, plafonds, franchises), forme lue et réécrite par DefinitionReader.';
comment on column product.product_version.fingerprint is
    'Empreinte figée à la soumission (DefinitionFingerprint) ; effacée à chaque modification de la définition.';
comment on column product.product_version.created_by is 'Sujet (sub) du jeton de l''auteur de la version.';

-- Une seule version ouverte (en conception ou en cours de visa) par produit.
create unique index product_version_one_open on product.product_version (tenant_id, product_id)
    where status in ('DRAFT', 'SUBMITTED', 'CHANGES_REQUESTED', 'LEGALLY_APPROVED', 'CARRIER_APPROVED');
