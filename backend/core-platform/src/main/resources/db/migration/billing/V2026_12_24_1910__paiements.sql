-- Encaissement (§5.4) : demandes de paiement mobile money d'un devis prêt à émettre, compte marchand du locataire par
-- moyen de paiement (décision n°8), notifications de l'opérateur reçues (idempotence) et notifications orphelines.
create schema billing;

-- Compte marchand vers lequel les paiements d'un moyen sont dirigés : celui de l'assureur qui porte le risque, ou celui
-- du distributeur quand il agrège les encaissements.
create table billing.merchant_account (
    tenant_id    uuid        not null references org.tenant (id),
    method       text        not null check (method in ('ORANGE_MONEY')),
    holder_kind  text        not null check (holder_kind in ('INSURER', 'DISTRIBUTOR')),
    holder_name  text        not null check (length(holder_name) between 1 and 200),
    account_code text        not null check (length(account_code) between 1 and 100),
    created_at   timestamptz not null default now(),
    primary key (tenant_id, method)
);

create table billing.payment_request (
    id                    uuid          primary key default uuidv7(),
    tenant_id             uuid          not null references org.tenant (id),
    reference             text          not null unique check (reference ~ '^PAI-[0-9A-HJKMNP-TV-Z]{10}$'),
    subject_type          text          not null check (subject_type in ('QUOTE')),
    subject_id            uuid          not null,
    subject_label         text          not null,
    method                text          not null check (method in ('ORANGE_MONEY')),
    provider              text          not null check (provider ~ '^[a-z][a-z0-9-]{1,29}$'),
    amount                numeric(18,2) not null check (amount > 0),
    currency              text          not null check (currency ~ '^[A-Z]{3}$'),
    instalment            integer       not null check (instalment > 0),
    instalments           integer       not null check (instalments >= instalment),
    payer_phone           text          not null check (payer_phone ~ '^\+[1-9][0-9]{7,14}$'),
    merchant_holder_kind  text          not null check (merchant_holder_kind in ('INSURER', 'DISTRIBUTOR')),
    merchant_holder_name  text          not null,
    merchant_account_code text          not null,
    status                text          not null
                                        check (status in ('CREATED', 'PENDING', 'CONFIRMED', 'FAILED', 'EXPIRED', 'CANCELLED')),
    created_at            timestamptz   not null,
    created_by            text          not null,
    expires_at            timestamptz   not null,
    notified_at           timestamptz,
    confirmed_at          timestamptz,
    transaction_id        text,
    failed_at             timestamptz,
    failure_reason        text          check (length(failure_reason) <= 500),
    cancelled_at          timestamptz,
    cancelled_by          text,
    expired_at            timestamptz,
    anomaly               text          check (anomaly in ('DOUBLE_PAYMENT', 'LATE_CONFIRMATION', 'AMOUNT_MISMATCH')),
    last_checked_at       timestamptz,
    updated_at            timestamptz   not null default now(),
    version               bigint        not null default 0,
    constraint payment_confirmed_check
        check (status <> 'CONFIRMED' or (confirmed_at is not null and transaction_id is not null)),
    constraint payment_failed_check check (status <> 'FAILED' or failed_at is not null),
    constraint payment_cancelled_check check (status <> 'CANCELLED' or (cancelled_at is not null and cancelled_by is not null))
);

-- Une seule demande active par objet ; les plus récentes d'abord.
create unique index payment_request_active on billing.payment_request (tenant_id, subject_type, subject_id)
    where status in ('CREATED', 'PENDING');
create index payment_request_subject on billing.payment_request (tenant_id, subject_type, subject_id, created_at desc);

comment on column billing.payment_request.confirmed_at is
    'Horodatage du paiement confirmé par l''opérateur : la prise d''effet ne peut pas le précéder (R2).';

-- Notifications de l'opérateur et résultats d'interrogation déjà traités : une même notification ne s'applique qu'une fois.
create table billing.payment_event (
    provider       text          not null,
    event_id       text          not null check (length(event_id) between 1 and 200),
    tenant_id      uuid          not null references org.tenant (id),
    request_id     uuid          not null references billing.payment_request (id),
    source         text          not null check (source in ('NOTIFICATION', 'POLL')),
    status         text          not null check (status in ('SUCCESS', 'FAILED')),
    transaction_id text,
    amount         numeric(18,2),
    currency       text,
    occurred_at    timestamptz,
    reason         text,
    received_at    timestamptz   not null default now(),
    primary key (provider, event_id)
);

do $$
declare
    t text;
begin
    foreach t in array array['merchant_account', 'payment_request', 'payment_event'] loop
        execute format('alter table billing.%I enable row level security', t);
        execute format('alter table billing.%I force row level security', t);
        execute format('create policy tenant_isolation on billing.%I'
            || ' using (tenant_id = nullif(current_setting(''app.tenant_id'', true), '''')::uuid)'
            || ' with check (tenant_id = nullif(current_setting(''app.tenant_id'', true), '''')::uuid)', t);
    end loop;
end
$$;

-- Correspondance référence → locataire, hors isolation : seule porte des notifications de l'opérateur et de
-- l'interrogation planifiée, qui n'ont pas de locataire de requête. Aucune donnée personnelle.
-- next_check_at : prochaine interrogation de l'opérateur par le planificateur, tant que la demande est ouverte.
create table billing.payment_lookup (
    reference     text        primary key,
    tenant_id     uuid        not null references org.tenant (id),
    request_id    uuid        not null unique references billing.payment_request (id),
    open          boolean     not null default true,
    next_check_at timestamptz not null
);
create index payment_lookup_due on billing.payment_lookup (next_check_at) where open;

-- Notifications signées dont la référence est inconnue : gardées pour l'exploitation, jamais appliquées.
create table billing.orphan_notification (
    id          uuid        primary key default uuidv7(),
    provider    text        not null,
    event_id    text        not null,
    reference   text,
    payload     text        not null,
    received_at timestamptz not null default now(),
    unique (provider, event_id)
);

grant usage on schema billing to "${appUser}";
grant select on billing.merchant_account to "${appUser}";
grant select, insert, update on billing.payment_request to "${appUser}";
grant select, insert on billing.payment_event to "${appUser}";
grant select, insert, update on billing.payment_lookup to "${appUser}";
grant select, insert on billing.orphan_notification to "${appUser}";
