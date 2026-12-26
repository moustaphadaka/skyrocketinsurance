-- Contrats (§5.6, module policy du §8.2, ADR-0038) : émis depuis un devis prêt à émettre et payé, numérotés
-- POL-<année>-<n> par locataire et par année. Le contrat fige le prix du devis (formule, options, garanties, quittance du
-- pack, échéancier) et sa saisie ; sa garantie commence au plus tôt au paiement confirmé (starts_at) et court jusqu'au
-- dernier jour couvert inclus (ends_on). Nom du client et référence du devis sont recopiés à l'émission : pas de
-- jointure entre schémas.
create schema policy;

create table policy.counter (
    tenant_id uuid    not null references org.tenant (id),
    year      integer not null,
    last      integer not null,
    primary key (tenant_id, year)
);

create table policy.policy (
    id                 uuid          primary key default uuidv7(),
    tenant_id          uuid          not null references org.tenant (id),
    number             text          not null check (number ~ '^POL-[0-9]{4}-[0-9]{6,}$'),
    quote_id           uuid          not null,
    quote_reference    text          not null,
    party_id           uuid          not null,
    party_name         text          not null,
    product_code       text          not null,
    version_number     text          not null,
    plan               text          not null,
    options            text[]        not null default '{}',
    inputs             jsonb         not null check (jsonb_typeof(inputs) = 'object'),
    price              jsonb         not null check (jsonb_typeof(price) = 'object'),
    total              numeric(18,2) not null,
    currency           text          not null check (currency ~ '^[A-Z]{3}$'),
    starts_at          timestamptz   not null,
    ends_on            date          not null,
    status             text          not null check (status in ('IN_FORCE')),
    issued_at          timestamptz   not null,
    issued_by          text          not null,
    payment_request_id uuid          not null,
    updated_at         timestamptz   not null default now(),
    version            bigint        not null default 0,
    unique (tenant_id, number)
);
create unique index policy_quote on policy.policy (tenant_id, quote_id);
create index policy_party on policy.policy (tenant_id, party_id, id desc);
create index policy_recent on policy.policy (tenant_id, id desc);

do $$
declare
    t text;
begin
    foreach t in array array['counter', 'policy'] loop
        execute format('alter table policy.%I enable row level security', t);
        execute format('alter table policy.%I force row level security', t);
        execute format('create policy tenant_isolation on policy.%I'
            || ' using (tenant_id = nullif(current_setting(''app.tenant_id'', true), '''')::uuid)'
            || ' with check (tenant_id = nullif(current_setting(''app.tenant_id'', true), '''')::uuid)', t);
    end loop;
end
$$;

grant usage on schema policy to "${appUser}";
grant select, insert, update on policy.counter to "${appUser}";
grant select, insert, update on policy.policy to "${appUser}";
