-- Avenants tarifés (§5.6, ADR-0006, ADR-0046).
--
-- policy.policy porte le risque courant : formule, garanties, variables, prix et, désormais, les réponses au
-- questionnaire, reprises du devis d'origine pour les contrats déjà émis. Un avenant les remplace.
--
-- policy.transaction accepte le type ENDORSEMENT. policy.endorsement garde, pour chaque avenant, le motif, les
-- réponses changées (avant, après), la formule, les garanties et le prix avant et après, la différence de prime au
-- prorata (composantes signées : positive pour une prime complémentaire, négative pour une ristourne) et la
-- quittance émise. Ajout seul, comme les transactions.
alter table policy.policy add column answers jsonb not null default '{}' check (jsonb_typeof(answers) = 'object');

alter table policy.policy no force row level security;
alter table quote.quote no force row level security;
update policy.policy p set answers = q.answers
from quote.quote q
where q.id = p.quote_id and q.tenant_id = p.tenant_id;
alter table policy.policy force row level security;
alter table quote.quote force row level security;

alter table policy.transaction drop constraint transaction_type_check;
alter table policy.transaction add constraint transaction_type_check
    check (type in ('NEW_BUSINESS', 'SUSPENSION', 'REINSTATEMENT', 'CANCELLATION', 'ANNULMENT', 'DUPLICATE',
                    'ENDORSEMENT'));

create table policy.endorsement (
    transaction_id  uuid          primary key references policy.transaction (id),
    tenant_id       uuid          not null references org.tenant (id),
    policy_id       uuid          not null references policy.policy (id),
    sequence        integer       not null check (sequence > 1),
    reason          text          not null
        check (reason in ('VEHICLE_CHANGE', 'RISK_CHANGE', 'PLAN_CHANGE', 'COVERAGE_CHANGE')),
    changes         jsonb         not null check (jsonb_typeof(changes) = 'array'),
    plan_before     text          not null,
    plan_after      text          not null,
    options_before  text[]        not null default '{}',
    options_after   text[]        not null default '{}',
    price_before    jsonb         not null check (jsonb_typeof(price_before) = 'object'),
    price_after     jsonb         not null check (jsonb_typeof(price_after) = 'object'),
    net_change      numeric(18,2) not null,
    taxes_change    numeric(18,2) not null,
    rounding_change numeric(18,2) not null,
    total_change    numeric(18,2) not null,
    invoice_id      uuid,
    unique (tenant_id, policy_id, sequence)
);

alter table policy.endorsement enable row level security;
alter table policy.endorsement force row level security;
create policy tenant_isolation on policy.endorsement
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

grant select, insert on policy.endorsement to "${appUser}";
