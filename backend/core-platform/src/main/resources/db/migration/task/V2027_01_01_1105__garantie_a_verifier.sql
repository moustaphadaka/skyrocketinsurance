-- Garantie à vérifier (§6.2, ADR-0051) : un sinistre déclaré dont une vérification échoue ou demande une vérification
-- attend la décision d'un gestionnaire sinistres (ouvrir le dossier ou refuser la prise en charge) ; la décision ferme
-- la tâche.
alter table task.task drop constraint task_kind_check;
alter table task.task add constraint task_kind_check check (kind in (
    'PRODUCT_LEGAL_REVIEW', 'PRODUCT_CARRIER_REVIEW', 'PRODUCT_PUBLICATION', 'PRODUCT_REWORK',
    'DELEGATION_APPROVAL', 'QUOTE_REFERRAL', 'QUOTE_TRANSFER', 'QUOTE_COMPLEMENT', 'PAYMENT_ANOMALY',
    'PAYMENT_VALIDATION', 'CASH_CLOSING', 'DOCUMENT_REVIEW', 'DOCUMENT_AUDIT', 'REFUND_PAYMENT',
    'PREMIUM_FOLLOW_UP', 'INFORMATION_NOTICE', 'CLAIM_COVERAGE_REVIEW', 'MANUAL'));
