-- Quittances d'un terme (§5.6, §5.7, §5.8, ADR-0047) : une échéance n/N porte le numéro du terme du contrat qu'elle
-- règle (1 pour l'échéancier émis avec le contrat, 2 pour celui du premier renouvellement…). Les primes d'avenant et
-- les remboursements n'ont pas de terme. Une échéance annulée (proposition de renouvellement revue ou retirée) laisse
-- sa place à celle qui la remplace : l'unicité ne porte que sur les échéances non annulées.
alter table billing.invoice add column term integer check (term is null or term > 0);

alter table billing.invoice no force row level security;
update billing.invoice set term = 1 where instalment is not null;
alter table billing.invoice force row level security;

alter table billing.invoice add constraint invoice_term_instalment_check check ((term is null) = (instalment is null));

drop index billing.invoice_subject_instalment;
create unique index invoice_subject_instalment on billing.invoice (tenant_id, subject_type, subject_id, term, instalment)
    where kind = 'PREMIUM' and instalment is not null and status <> 'CANCELLED';
