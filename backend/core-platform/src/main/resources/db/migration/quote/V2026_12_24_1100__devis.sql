-- Devis (§5.1 étapes 5 et 7, §5.2) : une ligne par révision, numéro par locataire et par année, instantané figé du
-- prix à la tarification. L'expiration (EXPIRED) se calcule à la lecture depuis valid_until : elle n'est pas stockée.
create schema quote;

create table quote.counter (
    tenant_id uuid    not null references org.tenant (id),
    year      integer not null check (year between 2000 and 9999),
    last      integer not null check (last >= 1),
    primary key (tenant_id, year)
);

comment on table quote.counter is 'Dernier numéro de devis attribué, par locataire et par année.';

create table quote.quote (
    id             uuid        primary key default uuidv7(),
    tenant_id      uuid        not null references org.tenant (id),
    number         text        not null check (number ~ '^DEV-[0-9]{4}-[0-9]{6,}$'),
    revision       integer     not null check (revision >= 1),
    party_id       uuid        not null references party.party (id),
    product_code   text        not null,
    version_number text        not null check (version_number ~ '^[0-9]+\.[0-9]+$'),
    plan           text        not null,
    options        text[]      not null default '{}',
    inputs         jsonb       not null default '{}',
    effective_date date        not null,
    status         text        not null check (status in ('DRAFT', 'PRICED', 'ISSUED', 'SUPERSEDED', 'CANCELLED')),
    price          jsonb,
    total          numeric,
    currency       text        check (currency ~ '^[A-Z]{3}$'),
    valid_until    date,
    issued_at      timestamptz,
    issued_by      text,
    superseded_by  uuid        references quote.quote (id),
    created_at     timestamptz not null default now(),
    created_by     text        not null,
    updated_at     timestamptz,
    updated_by     text,
    version        bigint      not null default 0,
    unique (tenant_id, number, revision),
    check (status <> 'DRAFT' or price is null),
    check (status not in ('PRICED', 'ISSUED') or (price is not null and total is not null and currency is not null)),
    check (status <> 'ISSUED' or (valid_until is not null and issued_at is not null and issued_by is not null)),
    check (status <> 'SUPERSEDED' or superseded_by is not null)
);

comment on column quote.quote.price is 'Instantané du prix de vente (SalePrice) figé à la tarification.';
comment on column quote.quote.total is 'Prime TTC de l''instantané, pour lister et filtrer.';

create index quote_by_party on quote.quote (tenant_id, party_id, id desc);
create index quote_by_author on quote.quote (tenant_id, created_by, id desc);
create index quote_by_status on quote.quote (tenant_id, status, id desc);

do $$
declare
    t text;
begin
    foreach t in array array['counter', 'quote'] loop
        execute format('alter table quote.%I enable row level security', t);
        execute format('alter table quote.%I force row level security', t);
        execute format('create policy tenant_isolation on quote.%I'
                       ' using (tenant_id = nullif(current_setting(''app.tenant_id'', true), '''')::uuid)'
                       ' with check (tenant_id = nullif(current_setting(''app.tenant_id'', true), '''')::uuid)', t);
    end loop;
end
$$;

-- Un devis ne se supprime pas : il s'abandonne ou se remplace par sa révision suivante.
grant usage on schema quote to "${appUser}";
grant select, insert, update on quote.counter, quote.quote to "${appUser}";
