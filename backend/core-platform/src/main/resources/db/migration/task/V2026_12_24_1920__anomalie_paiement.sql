-- Anomalie de paiement (§5.4) : double paiement, confirmation tardive ou montant différent. Tâche PAYMENT_ANOMALY de la
-- file TENANT_ADMIN, terminée à la main une fois le remboursement ou la régularisation faits hors de l'application.
alter table task.task drop constraint task_kind_check;
alter table task.task add constraint task_kind_check check (kind in (
    'PRODUCT_LEGAL_REVIEW', 'PRODUCT_CARRIER_REVIEW', 'PRODUCT_PUBLICATION', 'PRODUCT_REWORK',
    'DELEGATION_APPROVAL', 'QUOTE_REFERRAL', 'QUOTE_TRANSFER', 'QUOTE_COMPLEMENT', 'PAYMENT_ANOMALY', 'MANUAL'));
