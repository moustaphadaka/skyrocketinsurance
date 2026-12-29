-- Transactions immuables et versions bi-temporelles du contrat (§5.6, §10, décision n°7, ADR-0006).
--
-- policy.transaction : journal en ajout seul (affaire nouvelle, suspension, remise en vigueur, résiliation), numéroté
-- par contrat, avec sa date d'effet, son enregistrement, son motif, sa ristourne et le terme qu'elle laisse.
--
-- policy.version : état du contrat (en vigueur, suspendu, résilié) sur une période de dates d'effet (valid), tel que
-- connu sur une période d'enregistrement (recorded). Une transaction clôt les versions courantes qu'elle change
-- (borne haute de recorded) et en enregistre de nouvelles : rien ne s'efface, on sait « ce qui était couvert à la
-- date X, tel que connu à la date Y ». La contrainte d'exclusion interdit deux versions qui se chevauchent à la fois
-- en date d'effet et en enregistrement. (WITHOUT OVERLAPS ne porte que sur une période : la contrainte d'exclusion
-- porte sur les deux.)
create extension if not exists btree_gist with schema public;

create table policy.transaction (
    id           uuid          primary key default uuidv7(),
    tenant_id    uuid          not null references org.tenant (id),
    policy_id    uuid          not null references policy.policy (id),
    sequence     integer       not null check (sequence > 0),
    type         text          not null check (type in ('NEW_BUSINESS', 'SUSPENSION', 'REINSTATEMENT', 'CANCELLATION')),
    effective_on date          not null,
    recorded_at  timestamptz   not null,
    recorded_by  text          not null,
    reason       text,
    note         text          check (note is null or length(note) <= 500),
    refund       numeric(18,2) check (refund is null or refund >= 0),
    currency     text          check (currency is null or currency ~ '^[A-Z]{3}$'),
    ends_on      date          not null,
    document_id  uuid,
    unique (tenant_id, policy_id, sequence)
);

create table policy.version (
    id             uuid      primary key default uuidv7(),
    tenant_id      uuid      not null references org.tenant (id),
    policy_id      uuid      not null references policy.policy (id),
    transaction_id uuid      not null references policy.transaction (id),
    status         text      not null check (status in ('IN_FORCE', 'SUSPENDED', 'CANCELLED')),
    valid          daterange not null check (not isempty(valid) and not lower_inf(valid)),
    recorded       tstzrange not null check (not isempty(recorded) and not lower_inf(recorded)),
    constraint version_no_overlap exclude using gist (
        tenant_id with =, policy_id with =, valid with &&, recorded with &&)
);
create index version_current on policy.version (tenant_id, policy_id) where upper_inf(recorded);

do $$
declare
    t text;
begin
    foreach t in array array['transaction', 'version'] loop
        execute format('alter table policy.%I enable row level security', t);
        execute format('alter table policy.%I force row level security', t);
        execute format('create policy tenant_isolation on policy.%I'
            || ' using (tenant_id = nullif(current_setting(''app.tenant_id'', true), '''')::uuid)'
            || ' with check (tenant_id = nullif(current_setting(''app.tenant_id'', true), '''')::uuid)', t);
    end loop;
end
$$;

-- Ajout seul : une transaction ne se modifie ni ne s'efface ; une version ne se modifie que pour être close.
grant select, insert on policy.transaction to "${appUser}";
grant select, insert on policy.version to "${appUser}";
grant update (recorded) on policy.version to "${appUser}";

-- Les contrats déjà émis : leur affaire nouvelle et leur version en vigueur, sous isolation levée le temps de la reprise.
alter table policy.policy no force row level security;
alter table policy.transaction no force row level security;
alter table policy.version no force row level security;

insert into policy.transaction (tenant_id, policy_id, sequence, type, effective_on, recorded_at, recorded_by, currency,
                                ends_on)
select tenant_id, id, 1, 'NEW_BUSINESS', (starts_at at time zone 'UTC')::date, issued_at, issued_by, currency, ends_on
from policy.policy;

insert into policy.version (tenant_id, policy_id, transaction_id, status, valid, recorded)
select t.tenant_id, t.policy_id, t.id, 'IN_FORCE', daterange(t.effective_on, p.ends_on + 1), tstzrange(t.recorded_at, null)
from policy.transaction t
join policy.policy p on p.id = t.policy_id;

alter table policy.policy force row level security;
alter table policy.transaction force row level security;
alter table policy.version force row level security;

-- L'état ne se stocke plus : il se lit dans les versions, à une date d'effet.
alter table policy.policy drop column status;
