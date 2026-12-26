-- Encaissement hors ligne (§5.4, ADR-0037) : virement ou chèque à confirmer par un second valideur, clôture de caisse
-- à approuver. Tâches de la file TENANT_ADMIN, terminées par l'action dans la souscription.
alter table task.task drop constraint task_kind_check;
alter table task.task add constraint task_kind_check check (kind in (
    'PRODUCT_LEGAL_REVIEW', 'PRODUCT_CARRIER_REVIEW', 'PRODUCT_PUBLICATION', 'PRODUCT_REWORK',
    'DELEGATION_APPROVAL', 'QUOTE_REFERRAL', 'QUOTE_TRANSFER', 'QUOTE_COMPLEMENT', 'PAYMENT_ANOMALY',
    'PAYMENT_VALIDATION', 'CASH_CLOSING', 'MANUAL'));
