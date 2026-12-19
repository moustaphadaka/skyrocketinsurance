-- Idempotence des POST (§9.6, brouillon IETF « Idempotency-Key ») : la réponse d'une requête est
-- conservée 72 heures sous sa clé ; la même requête rejouée avec la même clé reçoit la même réponse
-- sans être traitée une seconde fois. Une ligne de statut 0 est une réservation : requête en cours.
create schema common;

create table common.idempotency_record (
    tenant_id        uuid        not null references org.tenant (id),
    key              text        not null check (length(key) between 1 and 255),
    request_hash     text        not null,
    status           integer     not null check (status = 0 or status between 100 and 499),
    content_type     text,
    content_language text,
    body             bytea,
    location         text,
    etag             text,
    created_at       timestamptz not null default now(),
    primary key (tenant_id, key)
);

comment on column common.idempotency_record.request_hash is 'SHA-256 de la méthode, du chemin, de la requête, de If-Match et du corps.';
comment on column common.idempotency_record.status is '0 pendant le traitement ; statut HTTP de la réponse conservée ensuite (jamais 5xx).';

create index idempotency_record_expiry on common.idempotency_record (tenant_id, created_at);

alter table common.idempotency_record enable row level security;
alter table common.idempotency_record force row level security;
create policy tenant_isolation on common.idempotency_record
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

grant usage on schema common to "${appUser}";
grant select, insert, update, delete on common.idempotency_record to "${appUser}";
