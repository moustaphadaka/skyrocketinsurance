-- Double validation des délégations au nom d'un autre administrateur (ADR-0049) : le proposant seul en poste décide
-- avec son code personnel et un motif, conservé ici à côté du motif de rejet ; nul pour une décision ordinaire.
alter table org.delegation
    add column on_behalf_reason text check (length(on_behalf_reason) <= 500);

-- Celui qui décide n'est jamais celui qui a proposé, sauf recours tracé par son motif.
alter table org.delegation drop constraint delegation_check;
alter table org.delegation
    add constraint delegation_four_eyes_check
        check (decided_by is null or decided_by <> proposed_by or on_behalf_reason is not null);
