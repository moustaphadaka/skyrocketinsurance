-- Audit par échantillonnage (§7.8) : validation automatique d'une pièce à confirmer ou infirmer par un agent de la
-- file UNDERWRITER, dans la console de revue ; fermée par l'audit.
alter table task.task drop constraint task_kind_check;
alter table task.task add constraint task_kind_check check (kind in (
    'PRODUCT_LEGAL_REVIEW', 'PRODUCT_CARRIER_REVIEW', 'PRODUCT_PUBLICATION', 'PRODUCT_REWORK',
    'DELEGATION_APPROVAL', 'QUOTE_REFERRAL', 'QUOTE_TRANSFER', 'QUOTE_COMPLEMENT', 'PAYMENT_ANOMALY',
    'PAYMENT_VALIDATION', 'CASH_CLOSING', 'DOCUMENT_REVIEW', 'DOCUMENT_AUDIT', 'MANUAL'));
