-- Acceptation du devis par le client (§5.1 étape 8, §5.5) : un code à usage unique envoyé par SMS ou WhatsApp au
-- téléphone du client, dicté à l'intermédiaire, vaut consentement. Le devis accepté garde sa validité d'émission ; le
-- dossier de preuve (schéma evidence) conserve les documents présentés, l'envoi du code et le consentement.
alter table quote.quote drop constraint quote_status_check;
alter table quote.quote add constraint quote_status_check
    check (status in ('DRAFT', 'PRICED', 'REFERRED', 'DECLINED', 'ISSUED', 'ACCEPTED', 'SUPERSEDED', 'CANCELLED'));

alter table quote.quote
    add column acceptance jsonb,
    add constraint quote_acceptance_object check (acceptance is null or jsonb_typeof(acceptance) = 'object'),
    add constraint quote_accepted_check
        check (status <> 'ACCEPTED' or (acceptance is not null and price is not null and valid_until is not null
                                        and issued_at is not null));

comment on column quote.quote.acceptance is
    'Acceptation du client : canal et numéro du code, envoi du code, saisie du bon code et auteur de la saisie.';

-- Codes d'acceptation : seul le condensat HMAC du code est conservé. Une nouvelle demande remplace le code en attente ;
-- le cinquième essai faux le verrouille ; le bon code le consomme.
create table quote.acceptance_code (
    id         uuid        primary key default uuidv7(),
    tenant_id  uuid        not null references org.tenant (id),
    quote_id   uuid        not null references quote.quote (id),
    channel    text        not null check (channel in ('SMS', 'WHATSAPP')),
    recipient  text        not null check (recipient ~ '^\+[1-9][0-9]{7,14}$'),
    code_hash  text        not null check (code_hash ~ '^[0-9a-f]{64}$'),
    sent_at    timestamptz not null,
    sent_by    text        not null,
    expires_at timestamptz not null check (expires_at > sent_at),
    attempts   integer     not null default 0 check (attempts >= 0),
    status     text        not null default 'PENDING' check (status in ('PENDING', 'USED', 'LOCKED', 'REPLACED'))
);

comment on table quote.acceptance_code is 'Codes d''acceptation envoyés au client (condensat HMAC, jamais le code).';

create index acceptance_code_by_quote on quote.acceptance_code (tenant_id, quote_id, sent_at desc);
create unique index acceptance_code_one_pending on quote.acceptance_code (quote_id) where status = 'PENDING';

alter table quote.acceptance_code enable row level security;
alter table quote.acceptance_code force row level security;
create policy tenant_isolation on quote.acceptance_code
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

grant select, insert, update on quote.acceptance_code to "${appUser}";
