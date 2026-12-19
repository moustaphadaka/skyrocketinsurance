-- Usine à produits (§4) : produits et versions de produit, isolés par locataire.
create schema product;

create table product.product (
    id               uuid        primary key default uuidv7(),
    tenant_id        uuid        not null references org.tenant (id),
    code             text        not null check (code ~ '^[A-Z0-9][A-Z0-9-]{1,39}$'),
    line_of_business text        not null check (line_of_business ~ '^[A-Z][A-Z_]{1,39}$'),
    jurisdiction     text        not null check (jurisdiction ~ '^[A-Z]{2}$'),
    name             jsonb       not null check (jsonb_typeof(name) = 'object' and name ? 'fr'),
    created_at       timestamptz not null default now(),
    version          bigint      not null default 0,
    unique (tenant_id, code),
    unique (tenant_id, id)
);

comment on column product.product.name is 'Libellés par langue, {"fr": ..., "en": ...} ; le français est obligatoire.';

create table product.product_version (
    id               uuid        primary key default uuidv7(),
    tenant_id        uuid        not null,
    product_id       uuid        not null,
    number           text        not null check (number ~ '^[0-9]+\.[0-9]+$'),
    status           text        not null default 'DRAFT' check (status in (
                         'DRAFT', 'TECH_REVIEW', 'SUBMITTED', 'CHANGES_REQUESTED', 'LEGALLY_APPROVED', 'REJECTED',
                         'CARRIER_APPROVED', 'SCHEDULED', 'PUBLISHED', 'SUSPENDED', 'RETIRED', 'ARCHIVED')),
    commercial_start date,
    published_at     timestamptz,
    created_at       timestamptz not null default now(),
    version          bigint      not null default 0,
    unique (product_id, number),
    -- Une version programmée ou publiée a une date de commercialisation ; une version publiée, une date de publication.
    check (status not in ('SCHEDULED', 'PUBLISHED', 'SUSPENDED', 'RETIRED', 'ARCHIVED') or commercial_start is not null),
    check (status not in ('PUBLISHED', 'SUSPENDED', 'RETIRED', 'ARCHIVED') or published_at is not null),
    -- La version appartient forcément au même locataire que son produit.
    foreign key (tenant_id, product_id) references product.product (tenant_id, id)
);

create index product_version_tenant_status on product.product_version (tenant_id, status);

alter table product.product enable row level security;
alter table product.product force row level security;
create policy tenant_isolation on product.product
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

alter table product.product_version enable row level security;
alter table product.product_version force row level security;
create policy tenant_isolation on product.product_version
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

grant usage on schema product to "${appUser}";
grant select, insert, update, delete on product.product, product.product_version to "${appUser}";
