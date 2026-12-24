-- Organisation d'un locataire (§3.3, §10.3) : entités légales, arbre des organisations, marque, rattachement des
-- utilisateurs (dont l'identité et les rôles vivent dans Keycloak), conventions de délégation et délégations
-- chiffrées et datées (§3.5), soumises à double validation (§3.6 n°4).

create table org.legal_entity (
    id         uuid        primary key default uuidv7(),
    tenant_id  uuid        not null references org.tenant (id),
    code       text        not null check (code ~ '^[A-Z0-9][A-Z0-9-]{1,31}$'),
    name       text        not null check (length(name) between 1 and 200),
    country    text        not null check (country ~ '^[A-Z]{2}$'),
    currency   text        not null check (currency ~ '^[A-Z]{3}$'),
    role       text        not null check (role in ('DISTRIBUTOR', 'CARRIER', 'INSURER')),
    created_at timestamptz not null default now(),
    unique (tenant_id, code),
    unique (tenant_id, id)
);

comment on column org.legal_entity.role is
    'DISTRIBUTOR : distribue pour un porteur (convention de délégation) ; CARRIER : porte le risque ; INSURER : les deux.';

create table org.organization (
    id              uuid        primary key default uuidv7(),
    tenant_id       uuid        not null,
    legal_entity_id uuid        not null,
    parent_id       uuid,
    code            text        not null check (code ~ '^[A-Z0-9][A-Z0-9-]{1,31}$'),
    name            text        not null check (length(name) between 1 and 200),
    kind            text        not null check (kind in (
                        'HEAD_OFFICE', 'DIRECTION', 'AGENCY', 'POINT_OF_SALE', 'GENERAL_AGENT', 'BROKER')),
    status          text        not null default 'ACTIVE' check (status in ('ACTIVE', 'CLOSED')),
    created_at      timestamptz not null default now(),
    version         bigint      not null default 0,
    unique (tenant_id, code),
    unique (tenant_id, id),
    check (parent_id is null or parent_id <> id),
    foreign key (tenant_id, legal_entity_id) references org.legal_entity (tenant_id, id),
    foreign key (tenant_id, parent_id) references org.organization (tenant_id, id)
);

create table org.brand (
    tenant_id     uuid        primary key references org.tenant (id),
    display_name  text        not null check (length(display_name) between 1 and 80),
    primary_color text        not null check (primary_color ~ '^#[0-9A-F]{6}$'),
    updated_at    timestamptz not null default now(),
    version       bigint      not null default 1
);

comment on table org.brand is 'Marque du locataire (décision n°16) : nom affiché et couleur principale des écrans.';

create table org.user_account (
    tenant_id       uuid        not null references org.tenant (id),
    username        text        not null check (username ~ '^[a-z0-9][a-z0-9._-]{1,62}$'),
    organization_id uuid        not null,
    attached_at     timestamptz not null default now(),
    primary key (tenant_id, username),
    foreign key (tenant_id, organization_id) references org.organization (tenant_id, id)
);

comment on table org.user_account is
    'Rattachement d''un utilisateur Keycloak (nom d''utilisateur) à une organisation ; identité et rôles restent dans Keycloak.';

create table org.delegation_agreement (
    id                  uuid          primary key default uuidv7(),
    tenant_id           uuid          not null,
    code                text          not null check (code ~ '^[A-Z0-9][A-Z0-9-]{1,31}$'),
    reference           text          not null check (length(reference) between 1 and 200),
    carrier_id          uuid          not null,
    distributor_id      uuid          not null,
    signed_on           date          not null,
    commission_percent  numeric(5, 2) not null check (commission_percent between 0 and 100),
    remittance_days     integer       not null check (remittance_days between 0 and 365),
    bordereau_frequency text          not null check (bordereau_frequency in ('MONTHLY', 'QUARTERLY')),
    created_at          timestamptz   not null default now(),
    unique (tenant_id, code),
    check (carrier_id <> distributor_id),
    foreign key (tenant_id, carrier_id) references org.legal_entity (tenant_id, id),
    foreign key (tenant_id, distributor_id) references org.legal_entity (tenant_id, id)
);

comment on table org.delegation_agreement is
    'Convention de délégation (§3.3) : le porteur délègue au distributeur des produits dans des plafonds (délégation AGREEMENT).';

create table org.delegation (
    id          uuid        primary key default uuidv7(),
    tenant_id   uuid        not null references org.tenant (id),
    holder_type text        not null check (holder_type in ('USER', 'ORGANIZATION', 'AGREEMENT')),
    holder      text        not null check (length(holder) between 2 and 63),
    valid_from  date        not null,
    powers      jsonb       not null check (jsonb_typeof(powers) = 'object'),
    status      text        not null default 'PENDING' check (status in ('PENDING', 'APPROVED', 'REJECTED')),
    proposed_by text        not null,
    proposed_at timestamptz not null default now(),
    decided_by  text,
    decided_at  timestamptz,
    reason      text        check (reason is null or length(reason) <= 500),
    -- Double validation : celui qui décide n'est jamais celui qui a proposé.
    check (decided_by is null or decided_by <> proposed_by),
    check ((status = 'PENDING') = (decided_at is null))
);

comment on table org.delegation is
    'Délégation chiffrée et datée (§3.5) : proposée, puis approuvée ou rejetée par un second administrateur. '
    'En vigueur à une date D : la dernière approuvée dont valid_from <= D.';

create index delegation_holder on org.delegation (tenant_id, holder_type, holder, valid_from desc);

do $$
declare
    t text;
begin
    foreach t in array array['legal_entity', 'organization', 'brand', 'user_account', 'delegation_agreement', 'delegation']
    loop
        execute format('alter table org.%I enable row level security', t);
        execute format('alter table org.%I force row level security', t);
        execute format(
            'create policy tenant_isolation on org.%I '
            'using (tenant_id = nullif(current_setting(''app.tenant_id'', true), '''')::uuid) '
            'with check (tenant_id = nullif(current_setting(''app.tenant_id'', true), '''')::uuid)', t);
    end loop;
end
$$;

-- Aucune suppression : une organisation se ferme, une délégation se remplace ; l'historique reste.
grant select, insert, update on org.legal_entity, org.organization, org.brand, org.user_account,
    org.delegation_agreement, org.delegation to "${appUser}";
