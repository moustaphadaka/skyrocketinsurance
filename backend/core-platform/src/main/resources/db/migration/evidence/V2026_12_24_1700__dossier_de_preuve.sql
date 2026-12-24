-- Dossier de preuve (§5.5, R4) : une suite d'étapes par objet (un devis, demain un contrat), en ajout seul. Chaque
-- étape porte l'empreinte SHA-256 de ses champs et de l'étape précédente, et le cachet Ed25519 de cette empreinte :
-- une modification, une suppression ou un cachet falsifié se voient à la relecture. Le rôle applicatif ne peut ni
-- modifier ni supprimer une étape.
create schema evidence;

create table evidence.step (
    tenant_id     uuid        not null references org.tenant (id),
    subject_type  text        not null check (subject_type ~ '^[A-Z][A-Z_]{1,29}$'),
    subject_id    uuid        not null,
    sequence      integer     not null check (sequence > 0),
    occurred_at   timestamptz not null,
    step          text        not null check (step ~ '^[A-Z][A-Z_]{1,49}$'),
    subject_label text        not null,
    actor_subject text        not null,
    actor_name    text        not null,
    ip            text,
    user_agent    text,
    documents     jsonb       not null default '[]' check (jsonb_typeof(documents) = 'array'),
    details       jsonb       not null default '{}' check (jsonb_typeof(details) = 'object'),
    previous_hash text        not null check (previous_hash ~ '^[0-9a-f]{64}$'),
    hash          text        not null check (hash ~ '^[0-9a-f]{64}$'),
    seal          text        not null,
    seal_key_id   text        not null check (seal_key_id ~ '^[0-9a-f]{16}$'),
    primary key (tenant_id, subject_type, subject_id, sequence)
);

comment on column evidence.step.hash is 'SHA-256 des champs de l''étape et de previous_hash (voir EvidenceHashes).';
comment on column evidence.step.seal is 'Signature Ed25519, en base64, de hash (texte hexadécimal en UTF-8).';

alter table evidence.step enable row level security;
alter table evidence.step force row level security;
create policy tenant_isolation on evidence.step
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

grant usage on schema evidence to "${appUser}";
grant select, insert on evidence.step to "${appUser}";
