-- Contrôle final de l'agent qui travaille seul (§5.1, §5.2 « ACCEPTED → READY_TO_BIND ») : un devis accepté devient
-- prêt à émettre sans transmission. Un devis transmis porte toujours sa transmission ; un devis prêt à émettre porte
-- l'acceptation du client, transmis ou non.
alter table quote.quote drop constraint quote_transferred_check;
alter table quote.quote
    add constraint quote_transferred_check
        check (status <> 'TRANSFERRED' or (transfer is not null and acceptance is not null)),
    add constraint quote_ready_to_bind_check
        check (status <> 'READY_TO_BIND' or acceptance is not null);
