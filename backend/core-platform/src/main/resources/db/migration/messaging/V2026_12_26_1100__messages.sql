-- Messages sortants (SMS, WhatsApp) : chaque message envoyé au client, son état chez le fournisseur et ses dates.
create schema messaging;

create table messaging.message (
    id               uuid        primary key default uuidv7(),
    tenant_id        uuid        not null references org.tenant (id),
    channel          text        not null check (channel in ('SMS', 'WHATSAPP')),
    recipient        text        not null,
    template         text,
    template_version integer,
    language         text,
    params           jsonb       not null default '{}'::jsonb,
    text             text        not null,
    purpose          text        not null,
    subject_id       uuid,
    party_id         uuid,
    status           text        not null
        check (status in ('QUEUED', 'SENT', 'DELIVERED', 'READ', 'FAILED', 'FALLBACK')),
    provider         text,
    provider_ref     text,
    attempts         integer     not null default 0 check (attempts >= 0),
    last_error       text,
    fallback_of      uuid        references messaging.message (id),
    created_at       timestamptz not null,
    sent_at          timestamptz,
    delivered_at     timestamptz,
    read_at          timestamptz,
    failed_at        timestamptz
);
create index message_party on messaging.message (tenant_id, party_id, created_at desc) where party_id is not null;
create index message_subject on messaging.message (tenant_id, subject_id, created_at desc);

alter table messaging.message enable row level security;
alter table messaging.message force row level security;
create policy tenant_isolation on messaging.message
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

-- File d'envoi, hors isolation : le répartiteur la parcourt pour tous les locataires puis envoie chaque message dans
-- son locataire. Aucune donnée personnelle.
create table messaging.message_queue (
    message_id      uuid        primary key references messaging.message (id),
    tenant_id       uuid        not null references org.tenant (id),
    next_attempt_at timestamptz not null,
    leased_until    timestamptz
);
create index message_queue_due on messaging.message_queue (next_attempt_at);

-- Correspondance référence du fournisseur → message, hors isolation : les accusés arrivent sans locataire.
create table messaging.provider_reference (
    provider     text not null,
    provider_ref text not null,
    tenant_id    uuid not null references org.tenant (id),
    message_id   uuid not null references messaging.message (id),
    primary key (provider, provider_ref)
);

grant usage on schema messaging to "${appUser}";
grant select, insert, update on messaging.message to "${appUser}";
grant select, insert, update, delete on messaging.message_queue to "${appUser}";
grant select, insert on messaging.provider_reference to "${appUser}";
