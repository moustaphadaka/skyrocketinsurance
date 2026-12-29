-- Annulation et duplicata du contrat (§5.6, ADR-0006).
--
-- ANNULMENT : le contrat devient nul depuis son début ; ses versions courantes sont closes et une version VOID est
-- enregistrée du début de la garantie, sans fin. DUPLICATE : un duplicata d'attestation ou de conditions
-- particulières, sans version nouvelle ; duplicate_of dit lequel, et seulement pour ce type.
alter table policy.transaction drop constraint transaction_type_check;
alter table policy.transaction add constraint transaction_type_check
    check (type in ('NEW_BUSINESS', 'SUSPENSION', 'REINSTATEMENT', 'CANCELLATION', 'ANNULMENT', 'DUPLICATE'));

alter table policy.transaction add column duplicate_of text
    check (duplicate_of is null or duplicate_of in ('ATTESTATION', 'POLICY_SCHEDULE'));
alter table policy.transaction add constraint transaction_duplicate_type_check
    check ((type = 'DUPLICATE') = (duplicate_of is not null));

alter table policy.version drop constraint version_status_check;
alter table policy.version add constraint version_status_check
    check (status in ('IN_FORCE', 'SUSPENDED', 'CANCELLED', 'VOID'));
