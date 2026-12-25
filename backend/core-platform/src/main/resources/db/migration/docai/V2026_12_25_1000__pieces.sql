-- Pièces du dossier de souscription (§7, module docai, ADR-0012) : rattachées au numéro du dossier (commun à ses
-- révisions), stockées dans le module document (document_id, sans jointure entre schémas), décidées par la politique
-- versionnée (code et version recopiés) ; la décision garde les contrôles, la consigne, les champs lus et les versions
-- du modèle, du prompt et du schéma. Une pièce remplacée par un nouveau dépôt du même type devient SUPERSEDED.
create schema docai;

create table docai.piece (
    id             uuid        primary key default uuidv7(),
    tenant_id      uuid        not null references org.tenant (id),
    quote_number   text        not null,
    quote_id       uuid        not null,
    document_type  text        not null
        check (document_type in ('IDENTITY', 'DRIVING_LICENCE', 'VEHICLE_REGISTRATION', 'VEHICLE_PHOTO')),
    document_id    uuid        not null,
    file_name      text        not null check (char_length(file_name) between 1 and 255),
    media_type     text        not null check (media_type in ('application/pdf', 'image/jpeg', 'image/png')),
    size_bytes     bigint      not null check (size_bytes > 0),
    sha256         text        not null check (sha256 ~ '^[0-9a-f]{64}$'),
    status         text        not null
        check (status in ('PENDING', 'VALIDATED', 'REJECTED', 'TO_REVIEW', 'SUPERSEDED')),
    policy_code    text        not null,
    policy_version text        not null,
    uploaded_at    timestamptz not null,
    uploaded_by    text        not null,
    decided_at     timestamptz,
    decided_by     text,
    decision       jsonb,
    version        bigint      not null default 0,
    constraint piece_decision_check check ((decided_at is null) = (decided_by is null))
);
create index piece_dossier on docai.piece (tenant_id, quote_number, document_type, id desc);

alter table docai.piece enable row level security;
alter table docai.piece force row level security;
create policy tenant_isolation on docai.piece
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

-- File de lecture des pièces en attente, hors isolation : le worker la parcourt pour tous les locataires puis traite
-- chaque pièce dans son locataire. Aucune donnée personnelle.
create table docai.piece_queue (
    piece_id        uuid        primary key references docai.piece (id),
    tenant_id       uuid        not null references org.tenant (id),
    next_attempt_at timestamptz not null,
    attempts        integer     not null default 0 check (attempts >= 0)
);
create index piece_queue_due on docai.piece_queue (next_attempt_at);

grant usage on schema docai to "${appUser}";
grant select, insert, update on docai.piece to "${appUser}";
grant select, insert, update, delete on docai.piece_queue to "${appUser}";
