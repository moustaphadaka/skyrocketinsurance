-- Quittances (§5.8, ADR-0038) : avis de prime d'un contrat, numérotés QUI-<année>-<n> par locataire et par année, avec
-- le détail de l'échéance (prime nette, accessoires, taxes, arrondi, total) et, une fois payés, leur lettrage sur la
-- demande de paiement confirmée. À ce lot, seule la quittance de la première échéance est émise, payée, à l'émission
-- du contrat.
create table billing.invoice_counter (
    tenant_id uuid    not null references org.tenant (id),
    year      integer not null,
    last      integer not null,
    primary key (tenant_id, year)
);

create table billing.invoice (
    id                 uuid          primary key default uuidv7(),
    tenant_id          uuid          not null references org.tenant (id),
    number             text          not null check (number ~ '^QUI-[0-9]{4}-[0-9]{6,}$'),
    subject_type       text          not null check (subject_type in ('POLICY')),
    subject_id         uuid          not null,
    subject_label      text          not null,
    instalment         integer       not null check (instalment > 0),
    instalments        integer       not null,
    due_date           date          not null,
    currency           text          not null check (currency ~ '^[A-Z]{3}$'),
    net_premium        numeric(18,2) not null,
    policy_fee         numeric(18,2) not null,
    taxes              numeric(18,2) not null,
    tax_lines          jsonb         not null default '[]' check (jsonb_typeof(tax_lines) = 'array'),
    rounding           numeric(18,2) not null,
    total              numeric(18,2) not null check (total >= 0),
    status             text          not null check (status in ('PAID')),
    payment_request_id uuid          references billing.payment_request (id),
    payment_reference  text,
    payment_method     text,
    transaction_id     text,
    paid_at            timestamptz,
    issued_at          timestamptz   not null,
    issued_by          text          not null,
    version            bigint        not null default 0,
    unique (tenant_id, number),
    constraint invoice_instalments_check check (instalments >= instalment),
    constraint invoice_paid_check check (status <> 'PAID'
        or (payment_request_id is not null and payment_reference is not null and paid_at is not null))
);
create unique index invoice_subject_instalment on billing.invoice (tenant_id, subject_type, subject_id, instalment);
create unique index invoice_payment on billing.invoice (payment_request_id) where payment_request_id is not null;

do $$
declare
    t text;
begin
    foreach t in array array['invoice_counter', 'invoice'] loop
        execute format('alter table billing.%I enable row level security', t);
        execute format('alter table billing.%I force row level security', t);
        execute format('create policy tenant_isolation on billing.%I'
            || ' using (tenant_id = nullif(current_setting(''app.tenant_id'', true), '''')::uuid)'
            || ' with check (tenant_id = nullif(current_setting(''app.tenant_id'', true), '''')::uuid)', t);
    end loop;
end
$$;

grant select, insert, update on billing.invoice_counter to "${appUser}";
grant select, insert on billing.invoice to "${appUser}";
