-- Procédure de non-paiement du pack juridictionnel (§5.7, ADR-0048) : pour une échéance impayée, mise en demeure
-- (avec son avis PDF), suspension puis résiliation du contrat, chacune datée du jour où elle est faite et liée à sa
-- transaction. Une procédure par échéance, au plus une ouverte par contrat ; elle se clôt une fois, au paiement (PAID)
-- ou quand le contrat prend fin (POLICY_ENDED).
create table policy.dunning (
    invoice_id                  uuid        primary key,
    tenant_id                   uuid        not null references org.tenant (id),
    policy_id                   uuid        not null references policy.policy (id),
    notice_on                   date        not null,
    notice_document_id          uuid,
    suspended_on                date,
    suspension_transaction_id   uuid        references policy.transaction (id),
    cancelled_on                date,
    cancellation_transaction_id uuid        references policy.transaction (id),
    closed_on                   date,
    outcome                     text        check (outcome in ('PAID', 'POLICY_ENDED')),
    created_at                  timestamptz not null default now(),
    check ((suspended_on is null) = (suspension_transaction_id is null)),
    check ((cancelled_on is null) = (cancellation_transaction_id is null)),
    check ((closed_on is null) = (outcome is null)),
    check (suspended_on is null or suspended_on >= notice_on),
    check (cancelled_on is null or (suspended_on is not null and cancelled_on >= suspended_on)),
    check (closed_on is null or closed_on >= notice_on)
);
create unique index dunning_open on policy.dunning (tenant_id, policy_id) where closed_on is null;
create index dunning_policy on policy.dunning (tenant_id, policy_id, notice_on);

alter table policy.dunning enable row level security;
alter table policy.dunning force row level security;
create policy tenant_isolation on policy.dunning
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

-- Une procédure ne change que par ses étapes et sa clôture.
grant select, insert on policy.dunning to "${appUser}";
grant update (suspended_on, suspension_transaction_id, cancelled_on, cancellation_transaction_id, closed_on, outcome)
    on policy.dunning to "${appUser}";
