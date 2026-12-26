-- Transmission du courtier vers l'agent (§5.1 étape 9, §5.3) : le courtier transmet un devis accepté à la corbeille
-- des agents souscripteurs de son locataire ; l'agent demande des compléments au courtier, prend le dossier en
-- charge (prêt à émettre) ou le refuse avec un motif. Un devis transmis ou prêt à émettre n'expire pas : l'émission
-- re-vérifiera le prix.
alter table quote.quote drop constraint quote_status_check;
alter table quote.quote add constraint quote_status_check
    check (status in ('DRAFT', 'PRICED', 'REFERRED', 'DECLINED', 'ISSUED', 'ACCEPTED', 'TRANSFERRED', 'READY_TO_BIND',
                      'SUPERSEDED', 'CANCELLED'));

alter table quote.quote
    add column transfer jsonb,
    add constraint quote_transfer_object check (transfer is null or jsonb_typeof(transfer) = 'object'),
    add constraint quote_transferred_check
        check (status not in ('TRANSFERRED', 'READY_TO_BIND') or (transfer is not null and acceptance is not null));

comment on column quote.quote.transfer is
    'Transmission à l''agent : auteur, date et mot du courtier, échanges de compléments, prise en charge ou refus motivé.';
