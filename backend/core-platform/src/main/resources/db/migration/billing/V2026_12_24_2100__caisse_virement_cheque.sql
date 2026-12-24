-- Caisse agence, virement et chèque (§5.4, ADR-0037) : compte bancaire du locataire (moyen BANK, vers lequel vont
-- virements, chèques et dépôts d'espèces), sessions de caisse par caissier, reçus numérotés par année, et demandes de
-- paiement hors ligne sur la table des demandes de 2G.
alter table billing.merchant_account drop constraint merchant_account_method_check;
alter table billing.merchant_account add constraint merchant_account_method_check
    check (method in ('ORANGE_MONEY', 'BANK'));

-- Session de caisse : ouverte par un caissier avec un fonds, close avec le montant compté (écart calculé par le serveur,
-- justifié s'il n'est pas nul, bordereau de dépôt), approuvée par un administrateur qui n'est pas le caissier.
create table billing.cash_session (
    id                uuid          primary key default uuidv7(),
    tenant_id         uuid          not null references org.tenant (id),
    cashier           text          not null,
    status            text          not null check (status in ('OPEN', 'CLOSED', 'APPROVED')),
    currency          text          not null check (currency ~ '^[A-Z]{3}$'),
    opening_float     numeric(18,2) not null check (opening_float >= 0),
    opened_at         timestamptz   not null,
    closed_at         timestamptz,
    expected_amount   numeric(18,2),
    counted_amount    numeric(18,2) check (counted_amount >= 0),
    discrepancy       numeric(18,2),
    justification     text          check (length(justification) between 1 and 1000),
    deposit_reference text          check (length(deposit_reference) between 1 and 100),
    approved_at       timestamptz,
    approved_by       text,
    approval_comment  text          check (length(approval_comment) between 1 and 1000),
    updated_at        timestamptz   not null default now(),
    version           bigint        not null default 0,
    constraint cash_closed_check check (status = 'OPEN' or (closed_at is not null and expected_amount is not null
        and counted_amount is not null and discrepancy is not null)),
    constraint cash_justified_check check (discrepancy is null or discrepancy = 0 or justification is not null),
    constraint cash_approved_check check (status <> 'APPROVED'
        or (approved_at is not null and approved_by is not null and approved_by <> cashier))
);
create unique index cash_session_open on billing.cash_session (tenant_id, cashier) where status = 'OPEN';
create index cash_session_cashier on billing.cash_session (tenant_id, cashier, id desc);

-- Numéro des reçus de caisse, par locataire et par année : REC-<année>-<n>.
create table billing.receipt_counter (
    tenant_id uuid    not null references org.tenant (id),
    year      integer not null,
    last      integer not null,
    primary key (tenant_id, year)
);

alter table billing.payment_request drop constraint payment_request_method_check;
alter table billing.payment_request add constraint payment_request_method_check
    check (method in ('ORANGE_MONEY', 'CASH', 'BANK_TRANSFER', 'CHEQUE'));
alter table billing.payment_request alter column payer_phone drop not null;
alter table billing.payment_request alter column expires_at drop not null;
alter table billing.payment_request
    add column payer_name         text check (length(payer_name) between 1 and 200),
    add column external_reference text check (length(external_reference) between 1 and 100),
    add column bank_name          text check (length(bank_name) between 1 and 100),
    add column receipt_number     text check (receipt_number ~ '^REC-[0-9]{4}-[0-9]{6}$'),
    add column cash_session_id    uuid references billing.cash_session (id),
    add column confirmed_by       text,
    add constraint payment_mobile_check
        check (method <> 'ORANGE_MONEY' or (payer_phone is not null and expires_at is not null)),
    add constraint payment_cash_check
        check (method <> 'CASH' or (receipt_number is not null and cash_session_id is not null)),
    add constraint payment_offline_check
        check (method not in ('BANK_TRANSFER', 'CHEQUE') or external_reference is not null),
    add constraint payment_cheque_check check (method <> 'CHEQUE' or bank_name is not null);
create unique index payment_request_receipt on billing.payment_request (tenant_id, receipt_number)
    where receipt_number is not null;
create index payment_request_cash_session on billing.payment_request (cash_session_id) where cash_session_id is not null;

do $$
declare
    t text;
begin
    foreach t in array array['cash_session', 'receipt_counter'] loop
        execute format('alter table billing.%I enable row level security', t);
        execute format('alter table billing.%I force row level security', t);
        execute format('create policy tenant_isolation on billing.%I'
            || ' using (tenant_id = nullif(current_setting(''app.tenant_id'', true), '''')::uuid)'
            || ' with check (tenant_id = nullif(current_setting(''app.tenant_id'', true), '''')::uuid)', t);
    end loop;
end
$$;

grant select, insert, update on billing.cash_session to "${appUser}";
grant select, insert, update on billing.receipt_counter to "${appUser}";
