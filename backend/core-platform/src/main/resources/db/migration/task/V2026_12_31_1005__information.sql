-- Information (validation « au nom de », ADR-0049) : une validation faite par un administrateur au nom d'une autre
-- personne, ou un code de validation défini ou remis à zéro, prévient les personnes concernées ; la tâche se termine
-- à la main, une fois l'information lue.
alter table task.task drop constraint task_kind_check;
alter table task.task add constraint task_kind_check check (kind in (
    'PRODUCT_LEGAL_REVIEW', 'PRODUCT_CARRIER_REVIEW', 'PRODUCT_PUBLICATION', 'PRODUCT_REWORK',
    'DELEGATION_APPROVAL', 'QUOTE_REFERRAL', 'QUOTE_TRANSFER', 'QUOTE_COMPLEMENT', 'PAYMENT_ANOMALY',
    'PAYMENT_VALIDATION', 'CASH_CLOSING', 'DOCUMENT_REVIEW', 'DOCUMENT_AUDIT', 'REFUND_PAYMENT',
    'PREMIUM_FOLLOW_UP', 'INFORMATION_NOTICE', 'MANUAL'));
