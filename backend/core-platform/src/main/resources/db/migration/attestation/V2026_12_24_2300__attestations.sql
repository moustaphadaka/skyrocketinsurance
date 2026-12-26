-- Attestations d'assurance (§5.9, module attestation du §8.2, ADR-0039) : délivrées à l'émission du contrat,
-- numérotées ATT-<année>-<n> par locataire et par année. Elles recopient le strict nécessaire du contrat (numéro,
-- assuré, plaque, produit, période, assureur) : pas de jointure entre schémas. Une attestation annulée garde son
-- motif, son auteur et son horodatage ; la base vérifie qu'ils vont ensemble.
create schema attestation;

create table attestation.counter (
    tenant_id uuid    not null references org.tenant (id),
    year      integer not null,
    last      integer not null,
    primary key (tenant_id, year)
);

create table attestation.attestation (
    id                uuid        primary key default uuidv7(),
    tenant_id         uuid        not null references org.tenant (id),
    number            text        not null check (number ~ '^ATT-[0-9]{4}-[0-9]{6,}$'),
    policy_id         uuid        not null,
    policy_number     text        not null,
    holder            text        not null,
    plate             text        check (plate is null or char_length(plate) between 1 and 100),
    product           text        not null,
    starts_at         timestamptz not null,
    ends_on           date        not null,
    insurer           text        not null,
    issued_at         timestamptz not null,
    issued_by         text        not null,
    revoked_at        timestamptz,
    revoked_by        text,
    revocation_reason text        check (revocation_reason is null or char_length(revocation_reason) between 1 and 500),
    version           bigint      not null default 0,
    unique (tenant_id, number),
    constraint attestation_revocation_check check (
        (revoked_at is null) = (revoked_by is null) and (revoked_at is null) = (revocation_reason is null)),
    constraint attestation_period_check check (ends_on >= (starts_at at time zone 'UTC')::date)
);
create index attestation_policy on attestation.attestation (tenant_id, policy_id, id desc);

do $$
declare
    t text;
begin
    foreach t in array array['counter', 'attestation'] loop
        execute format('alter table attestation.%I enable row level security', t);
        execute format('alter table attestation.%I force row level security', t);
        execute format('create policy tenant_isolation on attestation.%I'
            || ' using (tenant_id = nullif(current_setting(''app.tenant_id'', true), '''')::uuid)'
            || ' with check (tenant_id = nullif(current_setting(''app.tenant_id'', true), '''')::uuid)', t);
    end loop;
end
$$;

-- Correspondance attestation → locataire, hors isolation : seule porte de la vérification publique, qui n'a pas de
-- locataire de requête (le QR code est lu par n'importe qui). Aucune donnée personnelle.
create table attestation.attestation_lookup (
    id        uuid primary key references attestation.attestation (id),
    tenant_id uuid not null references org.tenant (id)
);

grant usage on schema attestation to "${appUser}";
grant select, insert, update on attestation.counter to "${appUser}";
grant select, insert, update on attestation.attestation to "${appUser}";
grant select, insert on attestation.attestation_lookup to "${appUser}";
