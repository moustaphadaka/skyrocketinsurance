-- Sinistres (§6.1 à §6.3, module claims du §8.2, ADR-0051) : déclaration sur un contrat, numérotée SIN-<année>-<n> par
-- locataire et par année, vérification automatique de la garantie (six vérifications, figées à la déclaration) et
-- décision : ouverture du dossier, sans intervention quand rien n'échoue ni ne demande de vérification, ou par le
-- gestionnaire ; refus motivé de la prise en charge. Numéro du contrat, client et produit sont recopiés à la
-- déclaration : pas de jointure entre schémas.
create schema claims;

create table claims.counter (
    tenant_id uuid    not null references org.tenant (id),
    year      integer not null,
    last      integer not null,
    primary key (tenant_id, year)
);

create table claims.claim (
    id                   uuid          primary key default uuidv7(),
    tenant_id            uuid          not null references org.tenant (id),
    number               text          not null check (number ~ '^SIN-[0-9]{4}-[0-9]{6,}$'),
    policy_id            uuid          not null,
    policy_number        text          not null,
    party_id             uuid          not null,
    party_name           text          not null,
    product_code         text          not null,
    version_number       text          not null,
    nature               text          not null check (nature in ('COLLISION', 'THEFT', 'FIRE', 'GLASS_BREAKAGE',
                                           'WATER_DAMAGE', 'NATURAL_EVENT', 'ELECTRICAL_DAMAGE', 'BODILY_INJURY',
                                           'BREAKDOWN', 'LEGAL_DISPUTE', 'OTHER')),
    occurred_at          timestamptz   not null,
    declared_at          timestamptz   not null,
    declared_by          text          not null,
    channel              text          not null check (channel in ('BACK_OFFICE', 'PORTAL', 'AGENT')),
    place                text          not null check (length(place) between 1 and 200),
    latitude             numeric(9, 6) check (latitude between -90 and 90),
    longitude            numeric(9, 6) check (longitude between -180 and 180),
    circumstances        text          not null check (length(circumstances) between 1 and 4000),
    police_report        text          check (length(police_report) <= 100),
    amicable_report      boolean       not null,
    driver_name          text          check (length(driver_name) <= 200),
    driver_licence_valid boolean,
    usage_as_declared    boolean,
    third_parties        jsonb         not null,
    victims              jsonb         not null,
    witnesses            jsonb         not null,
    status               text          not null check (status in ('DECLARED', 'COVERAGE_REVIEW', 'OPEN', 'REJECTED')),
    checks               jsonb         not null,
    rejection_reason     text          check (rejection_reason in ('NOT_IN_FORCE', 'NOT_COVERED', 'LATE_DECLARATION',
                                           'EXCLUSION', 'OTHER')),
    decision_motive      text          check (length(decision_motive) <= 1000),
    decided_by           text,
    decided_at           timestamptz,
    version              bigint        not null default 0,
    check ((status = 'REJECTED') = (rejection_reason is not null))
);

create unique index claim_number on claims.claim (tenant_id, number);
create index claim_policy on claims.claim (tenant_id, policy_id, id desc);
create index claim_status on claims.claim (tenant_id, status, id desc);
create index claim_declarer on claims.claim (tenant_id, declared_by, id desc);

-- Changements d'état du sinistre, dans l'ordre : la déclaration (de rien à DECLARED), puis la décision, automatique ou
-- prise par une personne avec son motif.
create table claims.claim_transition (
    id          uuid        primary key default uuidv7(),
    tenant_id   uuid        not null references org.tenant (id),
    claim_id    uuid        not null references claims.claim (id),
    from_status text,
    to_status   text        not null,
    at          timestamptz not null,
    by_user     text        not null,
    automatic   boolean     not null,
    reason      text        check (length(reason) <= 1000)
);

create index claim_transition_claim on claims.claim_transition (tenant_id, claim_id, id);

do $$
declare
    t text;
begin
    foreach t in array array['counter', 'claim', 'claim_transition'] loop
        execute format('alter table claims.%I enable row level security', t);
        execute format('alter table claims.%I force row level security', t);
        execute format('create policy tenant_isolation on claims.%I'
            || ' using (tenant_id = nullif(current_setting(''app.tenant_id'', true), '''')::uuid)'
            || ' with check (tenant_id = nullif(current_setting(''app.tenant_id'', true), '''')::uuid)', t);
    end loop;
end
$$;

grant usage on schema claims to "${appUser}";
grant select, insert, update on claims.counter to "${appUser}";
grant select, insert, update on claims.claim to "${appUser}";
grant select, insert on claims.claim_transition to "${appUser}";
