-- Renouvellements (§5.6, §5.7, ADR-0006, ADR-0047).
--
-- policy.policy porte le terme courant : son numéro (1 à l'émission, +1 à chaque renouvellement) et son premier jour
-- couvert, repris de la date d'effet pour les contrats déjà émis. starts_at reste le début de la garantie à
-- l'émission ; ends_on devient le dernier jour couvert du terme courant.
--
-- policy.transaction accepte RENEWAL (nouvelle période) et NON_RENEWAL (refus du renouvellement, daté du lendemain du
-- dernier jour couvert).
--
-- policy.renewal garde chaque proposition de renouvellement : terme proposé, mode (tacite reconduction ou temporaire),
-- période, version de renouvellement, risque repris, conditions revues, prix, puis sa décision (acceptée, refusée,
-- expirée, retirée). Au plus une proposition ouverte par contrat, au plus une acceptée par terme.
alter table policy.policy
    add column term           integer not null default 1 check (term > 0),
    add column term_starts_on date;

alter table policy.policy no force row level security;
update policy.policy set term_starts_on = (starts_at at time zone 'UTC')::date;
alter table policy.policy force row level security;
alter table policy.policy alter column term_starts_on set not null;
alter table policy.policy add constraint policy_term_period_check check (term_starts_on <= ends_on);

alter table policy.transaction drop constraint transaction_type_check;
alter table policy.transaction add constraint transaction_type_check
    check (type in ('NEW_BUSINESS', 'SUSPENSION', 'REINSTATEMENT', 'CANCELLATION', 'ANNULMENT', 'DUPLICATE',
                    'ENDORSEMENT', 'RENEWAL', 'NON_RENEWAL'));

create table policy.renewal (
    id             uuid          primary key default uuidv7(),
    tenant_id      uuid          not null references org.tenant (id),
    policy_id      uuid          not null references policy.policy (id),
    term           integer       not null check (term > 1),
    state          text          not null check (state in ('PROPOSED', 'ACCEPTED', 'DECLINED', 'LAPSED', 'WITHDRAWN')),
    mode           text          not null check (mode in ('TACIT', 'TEMPORARY')),
    starts_on      date          not null,
    ends_on        date          not null,
    version_number text          not null,
    plan           text          not null,
    options        text[]        not null default '{}',
    inputs         jsonb         not null check (jsonb_typeof(inputs) = 'object'),
    answers        jsonb         not null check (jsonb_typeof(answers) = 'object'),
    changes        jsonb         not null check (jsonb_typeof(changes) = 'array'),
    price          jsonb         not null check (jsonb_typeof(price) = 'object'),
    total          numeric(18,2) not null,
    currency       text          not null check (currency ~ '^[A-Z]{3}$'),
    note           text          check (note is null or length(note) between 1 and 500),
    prepared_at    timestamptz   not null,
    prepared_by    text          not null,
    decided_at     timestamptz,
    decided_by     text,
    transaction_id uuid          references policy.transaction (id),
    check (starts_on <= ends_on),
    check ((state = 'PROPOSED') = (decided_at is null)),
    check ((decided_at is null) = (decided_by is null)),
    check (state <> 'ACCEPTED' or transaction_id is not null)
);
create unique index renewal_open on policy.renewal (tenant_id, policy_id) where state = 'PROPOSED';
create unique index renewal_accepted on policy.renewal (tenant_id, policy_id, term) where state = 'ACCEPTED';
create index renewal_policy on policy.renewal (tenant_id, policy_id, prepared_at);

alter table policy.renewal enable row level security;
alter table policy.renewal force row level security;
create policy tenant_isolation on policy.renewal
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

-- Une proposition ne change que par sa décision.
grant select, insert on policy.renewal to "${appUser}";
grant update (state, decided_at, decided_by, transaction_id) on policy.renewal to "${appUser}";
