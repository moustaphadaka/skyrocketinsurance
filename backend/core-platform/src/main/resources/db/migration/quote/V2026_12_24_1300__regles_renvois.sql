-- Règles de souscription au devis (§4.2, §5.2) : un renvoi met le devis en attente d'arbitrage (REFERRED) au niveau
-- de délégation demandé ; une exclusion ou un refus d'arbitre le termine (DECLINED). Les règles déclenchées sont dans
-- l'instantané du prix ; la décision de l'arbitre (accord ou refus) est conservée avec son motif.
alter table quote.quote drop constraint quote_status_check;
alter table quote.quote add constraint quote_status_check
    check (status in ('DRAFT', 'PRICED', 'REFERRED', 'DECLINED', 'ISSUED', 'SUPERSEDED', 'CANCELLED'));

alter table quote.quote
    add column referral_level   integer     check (referral_level between 1 and 3),
    add column decided_by       text,
    add column decided_at       timestamptz,
    add column decision_comment text        check (decision_comment is null or length(decision_comment) <= 1000),
    add constraint quote_priced_rules_check
        check (status not in ('REFERRED', 'DECLINED') or (price is not null and total is not null and currency is not null)),
    add constraint quote_referral_check
        check (status <> 'REFERRED' or (referral_level is not null and decided_by is null)),
    add constraint quote_decision_check
        check ((decided_by is null) = (decided_at is null) and (decided_by is null or referral_level is not null));

comment on column quote.quote.referral_level is 'Niveau de délégation demandé par le renvoi (1 à 3), conservé après la décision.';
comment on column quote.quote.decided_by is 'Arbitre qui a accordé ou refusé le renvoi.';
comment on column quote.quote.decision_comment is 'Commentaire de l''accord ou motif du refus.';
