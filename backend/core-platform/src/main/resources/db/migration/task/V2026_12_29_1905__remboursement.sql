-- Remboursement à effectuer (§5.8) : quittance de remboursement émise par une résiliation ou une annulation, à
-- rembourser à l'assuré par l'administrateur, qui l'enregistre dans la souscription ; fermée par l'enregistrement.
alter table task.task drop constraint task_kind_check;
alter table task.task add constraint task_kind_check check (kind in (
    'PRODUCT_LEGAL_REVIEW', 'PRODUCT_CARRIER_REVIEW', 'PRODUCT_PUBLICATION', 'PRODUCT_REWORK',
    'DELEGATION_APPROVAL', 'QUOTE_REFERRAL', 'QUOTE_TRANSFER', 'QUOTE_COMPLEMENT', 'PAYMENT_ANOMALY',
    'PAYMENT_VALIDATION', 'CASH_CLOSING', 'DOCUMENT_REVIEW', 'DOCUMENT_AUDIT', 'REFUND_PAYMENT', 'MANUAL'));
