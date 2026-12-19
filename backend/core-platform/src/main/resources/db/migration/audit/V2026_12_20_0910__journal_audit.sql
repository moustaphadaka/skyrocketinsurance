-- Journal d'audit (§8.6) : table en ajout seul ; chaque entrée contient l'empreinte de la précédente
-- (chaînage par locataire), si bien que toute modification ou suppression est détectable. Le rôle
-- applicatif ne peut ni modifier ni supprimer une entrée.
create schema audit;

create table audit.entry (
    tenant_id     uuid        not null references org.tenant (id),
    sequence      bigint      not null check (sequence > 0),
    occurred_at   timestamptz not null,
    action        text        not null check (action ~ '^[a-z][a-z0-9_.]{1,99}$'),
    object_type   text        not null check (object_type ~ '^[A-Z][A-Z0-9_]{1,49}$'),
    object_id     uuid,
    object_label  text,
    actor_subject text        not null,
    actor_name    text        not null,
    details       jsonb       not null default '{}' check (jsonb_typeof(details) = 'object'),
    previous_hash text        not null check (previous_hash ~ '^[0-9a-f]{64}$'),
    hash          text        not null check (hash ~ '^[0-9a-f]{64}$'),
    primary key (tenant_id, sequence)
);

comment on column audit.entry.hash is 'SHA-256 des champs de l''entrée et de previous_hash (voir AuditHashes).';

create index entry_object on audit.entry (tenant_id, object_type, object_id, sequence);

-- Tête de chaîne : dernière séquence et dernière empreinte du locataire. Verrouillée à chaque ajout,
-- elle ordonne les ajouts concurrents et révèle la suppression des dernières entrées.
create table audit.chain_head (
    tenant_id uuid   primary key references org.tenant (id),
    sequence  bigint not null check (sequence >= 0),
    hash      text   not null check (hash ~ '^[0-9a-f]{64}$')
);

alter table audit.entry enable row level security;
alter table audit.entry force row level security;
create policy tenant_isolation on audit.entry
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

alter table audit.chain_head enable row level security;
alter table audit.chain_head force row level security;
create policy tenant_isolation on audit.chain_head
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

grant usage on schema audit to "${appUser}";
grant select, insert on audit.entry to "${appUser}";
grant select, insert, update on audit.chain_head to "${appUser}";
