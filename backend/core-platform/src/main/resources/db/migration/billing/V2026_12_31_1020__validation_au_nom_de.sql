-- Validation des virements, des chèques et des caisses au nom d'un autre administrateur (ADR-0049) : le déclarant ou
-- le caissier seul en poste valide avec son code personnel et un motif, conservé ici ; nul pour une validation
-- ordinaire.
alter table billing.payment_request
    add column on_behalf_reason text check (length(on_behalf_reason) <= 500);

alter table billing.cash_session
    add column on_behalf_reason text check (length(on_behalf_reason) <= 500);

-- Le caissier n'approuve jamais sa propre caisse, sauf recours tracé par son motif.
alter table billing.cash_session drop constraint cash_approved_check;
alter table billing.cash_session
    add constraint cash_approved_check check (status <> 'APPROVED'
        or (approved_at is not null and approved_by is not null
            and (approved_by <> cashier or on_behalf_reason is not null)));
