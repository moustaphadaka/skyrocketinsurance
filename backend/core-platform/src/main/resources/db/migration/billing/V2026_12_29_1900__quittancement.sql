-- Quittancement (§5.8) : avis de prime de chaque échéance émis à l'émission du contrat (ISSUED, puis PAID quand le
-- paiement est lettré), échéances annulées par une résiliation ou une annulation (CANCELLED), quittance de
-- remboursement (REFUND) émise puis remboursée par l'administrateur (REFUNDED), PDF de la quittance. Une demande de
-- paiement porte désormais un devis (première échéance) ou une quittance (échéances suivantes).
alter table billing.invoice
    add column kind             text not null default 'PREMIUM' check (kind in ('PREMIUM', 'REFUND')),
    add column party_id         uuid,
    add column cancelled_at     timestamptz,
    add column cancelled_by     text,
    add column cancel_reason    text check (length(cancel_reason) between 1 and 500),
    add column refund_of        text check (refund_of in ('CANCELLATION', 'ANNULMENT')),
    add column refund_method    text check (refund_method in ('BANK_TRANSFER', 'CHEQUE', 'ORANGE_MONEY')),
    add column refund_reference text check (length(refund_reference) between 1 and 100),
    add column refunded_at      timestamptz,
    add column refunded_by      text,
    add column document_id      uuid,
    add column updated_at       timestamptz not null default now();

update billing.invoice i set party_id = p.party_id
from policy.policy p
where i.subject_type = 'POLICY' and p.id = i.subject_id;
alter table billing.invoice alter column party_id set not null;

alter table billing.invoice alter column instalment drop not null;
alter table billing.invoice alter column instalments drop not null;
alter table billing.invoice drop constraint invoice_status_check;
alter table billing.invoice
    add constraint invoice_status_check check (status in ('ISSUED', 'PAID', 'CANCELLED', 'REFUNDED')),
    add constraint invoice_kind_status_check check (
        (kind = 'PREMIUM' and status in ('ISSUED', 'PAID', 'CANCELLED'))
        or (kind = 'REFUND' and status in ('ISSUED', 'REFUNDED'))),
    add constraint invoice_kind_instalment_check
        check ((kind = 'PREMIUM') = (instalment is not null and instalments is not null)),
    add constraint invoice_refund_check check ((kind = 'REFUND') = (refund_of is not null)),
    add constraint invoice_refund_total_check check (kind <> 'REFUND' or total > 0),
    add constraint invoice_cancelled_check check (status <> 'CANCELLED'
        or (cancelled_at is not null and cancelled_by is not null and cancel_reason is not null)),
    add constraint invoice_refunded_check check (status <> 'REFUNDED'
        or (refund_method is not null and refund_reference is not null and refunded_at is not null
            and refunded_by is not null));

drop index billing.invoice_subject_instalment;
create unique index invoice_subject_instalment on billing.invoice (tenant_id, subject_type, subject_id, instalment)
    where kind = 'PREMIUM';
create index invoice_party on billing.invoice (tenant_id, party_id);

grant update on billing.invoice to "${appUser}";

alter table billing.payment_request drop constraint payment_request_subject_type_check;
alter table billing.payment_request add constraint payment_request_subject_type_check
    check (subject_type in ('QUOTE', 'INVOICE'));
