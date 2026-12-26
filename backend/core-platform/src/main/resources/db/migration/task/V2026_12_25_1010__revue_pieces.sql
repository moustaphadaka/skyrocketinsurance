-- IA documentaire (§7.6, ADR-0012) : pièce du dossier à vérifier par un agent (lien douteux, lecture incertaine ou
-- indisponible, client sans consentement au traitement automatisé). Tâche de la file UNDERWRITER, fermée par la
-- décision de l'agent sur la pièce.
alter table task.task drop constraint task_kind_check;
alter table task.task add constraint task_kind_check check (kind in (
    'PRODUCT_LEGAL_REVIEW', 'PRODUCT_CARRIER_REVIEW', 'PRODUCT_PUBLICATION', 'PRODUCT_REWORK',
    'DELEGATION_APPROVAL', 'QUOTE_REFERRAL', 'QUOTE_TRANSFER', 'QUOTE_COMPLEMENT', 'PAYMENT_ANOMALY',
    'PAYMENT_VALIDATION', 'CASH_CLOSING', 'DOCUMENT_REVIEW', 'MANUAL'));
