-- Quittances d'avenant (§5.6, §5.8, ADR-0046) : une prime complémentaire est une prime émise sans rang d'échéance,
-- qui porte le numéro de l'avenant (la séquence de sa transaction) ; une ristourne d'avenant est une quittance de
-- remboursement d'origine ENDORSEMENT, qui porte aussi ce numéro. Une prime porte soit une échéance n/N, soit un
-- numéro d'avenant ; un avenant n'a qu'une quittance.
alter table billing.invoice add column endorsement integer check (endorsement is null or endorsement > 1);

alter table billing.invoice drop constraint invoice_kind_instalment_check;
alter table billing.invoice drop constraint invoice_refund_of_check;
alter table billing.invoice
    add constraint invoice_refund_of_check check (refund_of in ('CANCELLATION', 'ANNULMENT', 'ENDORSEMENT')),
    add constraint invoice_kind_instalment_check check (
        (instalment is null) = (instalments is null)
        and case kind
            when 'PREMIUM' then (instalment is not null) <> (endorsement is not null)
            else instalment is null and (endorsement is not null) = (refund_of = 'ENDORSEMENT')
        end);

create unique index invoice_subject_endorsement on billing.invoice (tenant_id, subject_type, subject_id, endorsement)
    where endorsement is not null;
