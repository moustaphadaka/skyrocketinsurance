-- Documents générés (§5.5, module document du §8.2) : conditions particulières et quittances, demain attestations et
-- avenants. Les octets sont gardés avec leur empreinte SHA-256, reprise dans le dossier de preuve. En ajout seul : le
-- rôle applicatif ne modifie ni ne supprime un document, et la base vérifie que l'empreinte et la taille sont celles des
-- octets stockés.
create schema document;

create table document.document (
    id           uuid        primary key default uuidv7(),
    tenant_id    uuid        not null references org.tenant (id),
    subject_type text        not null check (subject_type ~ '^[A-Z][A-Z_]{1,29}$'),
    subject_id   uuid        not null,
    kind         text        not null check (kind ~ '^[A-Z][A-Z_]{1,49}$'),
    file_name    text        not null check (file_name ~ '^[A-Za-z0-9][A-Za-z0-9._-]{0,199}$'),
    media_type   text        not null check (media_type in ('application/pdf')),
    content      bytea       not null,
    size         integer     not null,
    sha256       text        not null,
    created_at   timestamptz not null,
    created_by   text        not null,
    constraint document_size_check check (size = octet_length(content)),
    constraint document_sha256_check check (sha256 = encode(sha256(content), 'hex'))
);
create index document_subject on document.document (tenant_id, subject_type, subject_id, id);

alter table document.document enable row level security;
alter table document.document force row level security;
create policy tenant_isolation on document.document
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

grant usage on schema document to "${appUser}";
grant select, insert on document.document to "${appUser}";
