-- Locataires de la plateforme (§8.6) : SkyRocket et, avec l'offre SaaS, les assureurs clients.
create schema org;

create table org.tenant (
    id         uuid        primary key default uuidv7(),
    code       text        not null unique check (code ~ '^[A-Z0-9][A-Z0-9-]{1,31}$'),
    name       text        not null check (length(name) between 1 and 200),
    created_at timestamptz not null default now()
);

comment on table org.tenant is 'Locataire de la plateforme (client SaaS) ; chaque ligne métier porte son tenant_id.';

-- Un locataire ne voit que sa propre fiche.
alter table org.tenant enable row level security;
alter table org.tenant force row level security;
create policy tenant_isolation on org.tenant
    using (id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (id = nullif(current_setting('app.tenant_id', true), '')::uuid);

grant usage on schema org to "${appUser}";
grant select on org.tenant to "${appUser}";
