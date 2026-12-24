-- Renvoi d'un devis pour arbitrage (§5.1 étape 6) : tâche de la file UNDERWRITER, fermée par l'accord, le refus,
-- la modification ou l'abandon du devis.
alter table task.task drop constraint task_kind_check;
alter table task.task add constraint task_kind_check check (kind in (
    'PRODUCT_LEGAL_REVIEW', 'PRODUCT_CARRIER_REVIEW', 'PRODUCT_PUBLICATION', 'PRODUCT_REWORK',
    'DELEGATION_APPROVAL', 'QUOTE_REFERRAL', 'MANUAL'));
