-- Conversion du devis en contrat (§5.1 étape 11, ADR-0038) : le devis prêt à émettre et payé devient BOUND, avec la
-- référence du contrat émis (identifiant, numéro, moment et auteur), posée dans la transaction d'émission.
alter table quote.quote drop constraint quote_status_check;
alter table quote.quote add constraint quote_status_check
    check (status in ('DRAFT', 'PRICED', 'REFERRED', 'DECLINED', 'ISSUED', 'ACCEPTED', 'TRANSFERRED', 'READY_TO_BIND',
                      'BOUND', 'SUPERSEDED', 'CANCELLED'));
alter table quote.quote
    add column binding jsonb,
    add constraint quote_binding_object check (binding is null or jsonb_typeof(binding) = 'object'),
    add constraint quote_bound_check check ((status = 'BOUND') = (binding is not null));
