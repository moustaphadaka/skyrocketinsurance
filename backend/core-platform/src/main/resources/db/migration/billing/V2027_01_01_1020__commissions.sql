-- Commissions des intermédiaires (§5.8, ADR-0050). Le contrat est rattaché une fois pour toutes à l'organisation du
-- vendeur à l'émission ; chaque quittance porte sa ligne de commission : assiette (prime nette), taux effectif du canal,
-- montant à la précision de la devise, règle d'acquisition et état. Une ligne acquise a sa date d'acquisition, qui la
-- place dans le bordereau du mois ; une reprise est une ligne négative, acquise, qui renvoie à la ligne reprise.
create table billing.commission_assignment (
    id           uuid        primary key default uuidv7(),
    tenant_id    uuid        not null references org.tenant (id),
    subject_type text        not null check (subject_type in ('POLICY')),
    subject_id   uuid        not null,
    intermediary text        not null,
    assigned_at  timestamptz not null,
    assigned_by  text        not null,
    unique (tenant_id, subject_type, subject_id)
);

create table billing.commission_line (
    id             uuid          primary key default uuidv7(),
    tenant_id      uuid          not null references org.tenant (id),
    subject_type   text          not null check (subject_type in ('POLICY')),
    subject_id     uuid          not null,
    subject_label  text          not null,
    invoice_id     uuid          not null references billing.invoice (id),
    invoice_number text          not null,
    intermediary   text          not null,
    channel        text          not null check (channel in ('AGENCY', 'POINT_OF_SALE', 'GENERAL_AGENT', 'BROKER')),
    product_code   text          not null,
    base           numeric(18,2) not null,
    rate           numeric(7,4)  not null check (rate > 0 and rate <= 100),
    amount         numeric(18,2) not null,
    currency       text          not null check (currency ~ '^[A-Z]{3}$'),
    acquisition    text          not null check (acquisition in ('ISSUANCE', 'COLLECTION')),
    status         text          not null check (status in ('PENDING', 'ACQUIRED', 'CANCELLED')),
    acquired_on    date,
    reverses       uuid          references billing.commission_line (id),
    created_at     timestamptz   not null,
    created_by     text          not null,
    version        bigint        not null default 0,
    check ((status = 'ACQUIRED') = (acquired_on is not null))
);
create index commission_line_subject on billing.commission_line (tenant_id, subject_id, created_at);
create index commission_line_invoice on billing.commission_line (tenant_id, invoice_id);
create unique index commission_line_reversal on billing.commission_line (tenant_id, reverses)
    where reverses is not null;
create index commission_line_statement on billing.commission_line (tenant_id, intermediary, acquired_on)
    where status = 'ACQUIRED';

comment on table billing.commission_line is
    'Ligne de commission d''une quittance : PENDING (en attente d''encaissement), ACQUIRED (acquise le acquired_on), CANCELLED (échéance annulée non payée) ; une reprise négative renvoie à la ligne reprise (reverses).';

alter table billing.commission_assignment enable row level security;
alter table billing.commission_assignment force row level security;
create policy tenant_isolation on billing.commission_assignment
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

alter table billing.commission_line enable row level security;
alter table billing.commission_line force row level security;
create policy tenant_isolation on billing.commission_line
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

grant select, insert on billing.commission_assignment to "${appUser}";
grant select, insert, update on billing.commission_line to "${appUser}";
