-- Transmission d'un devis accepté (§5.1 étape 9) : tâche QUOTE_TRANSFER de la file UNDERWRITER, fermée par la prise
-- en charge ou le refus ; tâche QUOTE_COMPLEMENT confiée au courtier, fermée par sa réponse ou le refus du dossier.
alter table task.task drop constraint task_kind_check;
alter table task.task add constraint task_kind_check check (kind in (
    'PRODUCT_LEGAL_REVIEW', 'PRODUCT_CARRIER_REVIEW', 'PRODUCT_PUBLICATION', 'PRODUCT_REWORK',
    'DELEGATION_APPROVAL', 'QUOTE_REFERRAL', 'QUOTE_TRANSFER', 'QUOTE_COMPLEMENT', 'MANUAL'));
