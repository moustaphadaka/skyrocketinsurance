-- Clients (§5.1 étape 1, §8.2, §10.2) : personnes physiques et morales, identifiants, contacts, adresse unique au
-- P0 et consentements datés, en ajout seul. Recherche approximative (trigrammes) et phonétique (double metaphone)
-- sur le nom replié, extensions du §8.6.
create extension if not exists pg_trgm with schema public;
create extension if not exists unaccent with schema public;
create extension if not exists fuzzystrmatch with schema public;

create schema party;

-- Nom replié : minuscules, sans accents, chaque suite de signes réduite à une espace. Immuable pour être indexé.
create function party.fold(value text) returns text
    language sql immutable parallel safe
    return btrim(regexp_replace(lower(public.unaccent('public.unaccent'::regdictionary, coalesce(value, ''))),
                                '[^a-z0-9]+', ' ', 'g'));

-- Clés phonétiques (double metaphone) des mots d'au moins deux lettres, sans doublon, triées.
create function party.phonetic_keys(value text) returns text[]
    language sql immutable parallel safe
    return (select coalesce(array_agg(distinct key order by key), '{}')
            from (select public.dmetaphone(word) as key
                  from unnest(string_to_array(party.fold(value), ' ')) as word
                  where length(word) >= 2) as keys
            where key <> '');

create table party.party (
    id                 uuid        primary key default uuidv7(),
    tenant_id          uuid        not null references org.tenant (id),
    kind               text        not null check (kind in ('PERSON', 'ORGANIZATION')),
    first_name         text        check (length(first_name) between 1 and 100),
    last_name          text        check (length(last_name) between 1 and 100),
    birth_date         date,
    gender             text        check (gender in ('F', 'M')),
    legal_name         text        check (length(legal_name) between 1 and 200),
    legal_form         text        check (length(legal_form) between 1 and 50),
    division_code      text        check (division_code ~ '^[A-Z]{2}(-[A-Z0-9]+)*$'),
    address_line       text        check (length(address_line) <= 300),
    latitude           numeric(9, 6) check (latitude between -90 and 90),
    longitude          numeric(9, 6) check (longitude between -180 and 180),
    plus_code          text        check (length(plus_code) <= 20),
    preferred_language text        not null default 'fr' check (preferred_language in ('fr', 'en')),
    search_name        text        not null,
    phonetic           text[]      not null default '{}',
    created_at         timestamptz not null default now(),
    created_by         text        not null,
    updated_at         timestamptz,
    updated_by         text,
    version            bigint      not null default 0,
    check ((kind = 'PERSON' and first_name is not null and last_name is not null and legal_name is null
                and legal_form is null)
        or (kind = 'ORGANIZATION' and legal_name is not null and first_name is null and last_name is null
                and birth_date is null and gender is null))
);

comment on column party.party.search_name is 'Nom affiché replié par party.fold : recherche par trigrammes.';
comment on column party.party.phonetic is 'Clés double metaphone des mots du nom : recherche phonétique.';

create index party_search_name on party.party using gin (search_name gin_trgm_ops);
create index party_phonetic on party.party using gin (phonetic);
create index party_birth_date on party.party (tenant_id, birth_date) where birth_date is not null;

create table party.identifier (
    id          uuid    primary key default uuidv7(),
    tenant_id   uuid    not null references org.tenant (id),
    party_id    uuid    not null references party.party (id),
    position    integer not null,
    type        text    not null check (type in ('NATIONAL_ID', 'PASSPORT', 'DRIVING_LICENCE', 'RCCM', 'TAX_ID')),
    country     text    not null check (country ~ '^[A-Z]{2}$'),
    value       text    not null check (value ~ '^[A-Z0-9]{3,40}$'),
    valid_until date,
    unique (tenant_id, type, country, value)
);

create index identifier_by_party on party.identifier (party_id, position);
create index identifier_by_value on party.identifier (tenant_id, value);

create table party.contact (
    id         uuid    primary key default uuidv7(),
    tenant_id  uuid    not null references org.tenant (id),
    party_id   uuid    not null references party.party (id),
    position   integer not null,
    kind       text    not null check (kind in ('PHONE', 'EMAIL')),
    value      text    not null check (length(value) between 3 and 254),
    is_primary boolean not null default false,
    whatsapp   boolean not null default false,
    check (kind = 'EMAIL' or value ~ '^\+[1-9][0-9]{7,14}$'),
    check (kind = 'PHONE' or not whatsapp)
);

create index contact_by_party on party.contact (party_id, position);
create index contact_by_value on party.contact (tenant_id, value);

create table party.consent (
    id          uuid        primary key default uuidv7(),
    tenant_id   uuid        not null references org.tenant (id),
    party_id    uuid        not null references party.party (id),
    purpose     text        not null check (purpose in ('DATA_PROCESSING', 'MARKETING', 'AUTOMATED_DOCUMENT_PROCESSING')),
    granted     boolean     not null,
    channel     text        not null check (channel in ('ASSISTED', 'PAPER', 'ONLINE')),
    recorded_at timestamptz not null default clock_timestamp(),
    recorded_by text        not null
);

comment on table party.consent is 'Consentements en ajout seul : le dernier par finalité fait foi.';

create index consent_by_party on party.consent (party_id, recorded_at, id);

do $$
declare
    t text;
begin
    foreach t in array array['party', 'identifier', 'contact', 'consent'] loop
        execute format('alter table party.%I enable row level security', t);
        execute format('alter table party.%I force row level security', t);
        execute format('create policy tenant_isolation on party.%I'
                       ' using (tenant_id = nullif(current_setting(''app.tenant_id'', true), '''')::uuid)'
                       ' with check (tenant_id = nullif(current_setting(''app.tenant_id'', true), '''')::uuid)', t);
    end loop;
end
$$;

-- Un client ne se supprime pas ; ses identifiants et contacts sont réécrits à chaque modification ; ses
-- consentements ne s'écrivent qu'en ajout.
grant usage on schema party to "${appUser}";
grant select, insert, update on party.party to "${appUser}";
grant select, insert, delete on party.identifier, party.contact to "${appUser}";
grant select, insert on party.consent to "${appUser}";
