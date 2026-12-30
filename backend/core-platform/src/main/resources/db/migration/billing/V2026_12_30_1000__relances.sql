-- Relances des échéances (§5.7, ADR-0048) : avis d'échéance avant la date (décalage négatif), relance d'impayé
-- après (décalage positif). Une relance au plus par échéance et par décalage ; elle ne change plus.
create table billing.invoice_reminder (
    tenant_id   uuid        not null references org.tenant (id),
    invoice_id  uuid        not null references billing.invoice (id),
    offset_days integer     not null check (offset_days <> 0),
    reminded_on date        not null,
    created_at  timestamptz not null default now(),
    primary key (invoice_id, offset_days)
);
create index invoice_reminder_tenant on billing.invoice_reminder (tenant_id, invoice_id);

alter table billing.invoice_reminder enable row level security;
alter table billing.invoice_reminder force row level security;
create policy tenant_isolation on billing.invoice_reminder
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

grant select, insert on billing.invoice_reminder to "${appUser}";

-- Échéances émises à relancer, par date d'échéance.
create index invoice_issued_due on billing.invoice (tenant_id, due_date) where status = 'ISSUED' and kind = 'PREMIUM';
