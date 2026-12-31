-- Code personnel de validation des administrateurs (validation « au nom de », ADR-0049) : un administrateur du
-- locataire valide au nom d'une autre personne avec ce code et un motif. Seule l'empreinte est conservée :
-- BCrypt de HMAC-SHA256(clé, locataire:identifiant:code). Cinq codes faux de suite bloquent le code quinze minutes ;
-- un autre administrateur le remet à zéro (la ligne est supprimée).
create table org.admin_validation_code (
    id              uuid        primary key default uuidv7(),
    tenant_id       uuid        not null references org.tenant (id),
    username        text        not null check (length(username) between 1 and 255),
    code_hash       text        not null check (code_hash like '$2%'),
    failed_attempts integer     not null default 0 check (failed_attempts >= 0),
    locked_until    timestamptz,
    created_at      timestamptz not null,
    updated_at      timestamptz not null,
    updated_by      text        not null,
    unique (tenant_id, username)
);

comment on table org.admin_validation_code is
    'Codes de validation des administrateurs (empreinte BCrypt d''un HMAC, jamais le code).';

alter table org.admin_validation_code enable row level security;
alter table org.admin_validation_code force row level security;
create policy tenant_isolation on org.admin_validation_code
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

grant select, insert, update, delete on org.admin_validation_code to "${appUser}";
