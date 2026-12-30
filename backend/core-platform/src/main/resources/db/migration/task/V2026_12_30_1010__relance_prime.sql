-- Prime à relancer (§5.8, §5.11) : échéance d'un contrat impayée depuis la veille, l'assuré à appeler par un
-- souscripteur ; fermée avec l'issue PAID au lettrage de l'échéance.
alter table task.task drop constraint task_kind_check;
alter table task.task add constraint task_kind_check check (kind in (
    'PRODUCT_LEGAL_REVIEW', 'PRODUCT_CARRIER_REVIEW', 'PRODUCT_PUBLICATION', 'PRODUCT_REWORK',
    'DELEGATION_APPROVAL', 'QUOTE_REFERRAL', 'QUOTE_TRANSFER', 'QUOTE_COMPLEMENT', 'PAYMENT_ANOMALY',
    'PAYMENT_VALIDATION', 'CASH_CLOSING', 'DOCUMENT_REVIEW', 'DOCUMENT_AUDIT', 'REFUND_PAYMENT',
    'PREMIUM_FOLLOW_UP', 'MANUAL'));
