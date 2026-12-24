-- Corbeille de tâches (§8.2, ADR-0016) : tâches humaines rangées dans des files par rôle, attribuables à une
-- personne, avec une échéance. Les tâches du circuit de visas et des délégations naissent et se ferment dans la
-- transaction de l'action qui les crée ou les accomplit ; une tâche libre est confiée par un administrateur.
create schema task;

create table task.task (
    id                 uuid        primary key default uuidv7(),
    tenant_id          uuid        not null references org.tenant (id),
    kind               text        not null check (kind in (
                           'PRODUCT_LEGAL_REVIEW', 'PRODUCT_CARRIER_REVIEW', 'PRODUCT_PUBLICATION', 'PRODUCT_REWORK',
                           'DELEGATION_APPROVAL', 'MANUAL')),
    title_fr           text        not null check (length(title_fr) between 1 and 300),
    title_en           text        not null check (length(title_en) between 1 and 300),
    description        text        check (description is null or length(description) <= 2000),
    subject_type       text,
    subject_id         uuid,
    subject_label      text,
    link               text,
    queue              text        check (queue is null or queue ~ '^[A-Z][A-Z_]*$'),
    assignee           text,
    excluded_subjects  text[]      not null default '{}',
    excluded_usernames text[]      not null default '{}',
    status             text        not null default 'OPEN' check (status in ('OPEN', 'COMPLETED')),
    outcome            text,
    comment            text        check (comment is null or length(comment) <= 2000),
    created_at         timestamptz not null default now(),
    created_by         text        not null,
    due_at             timestamptz not null,
    completed_at       timestamptz,
    completed_by       text,
    version            bigint      not null default 0,
    check (queue is not null or assignee is not null),
    check ((status = 'OPEN') = (completed_at is null))
);

comment on column task.task.queue is 'File : rôle métier dont chaque titulaire peut prendre la tâche.';
comment on column task.task.excluded_subjects is
    'Sujets (sub) écartés par la séparation des tâches : la tâche ne leur est ni montrée ni attribuable.';
comment on column task.task.excluded_usernames is 'Identifiants écartés par la séparation des tâches.';
comment on column task.task.due_at is 'Échéance : création plus le délai du type, en heures calendaires (§17.2 n°7).';

create index task_open_by_queue on task.task (tenant_id, queue, due_at) where status = 'OPEN';
create index task_by_assignee on task.task (tenant_id, assignee, status, due_at);
create index task_open_by_subject on task.task (tenant_id, subject_type, subject_id) where status = 'OPEN';

alter table task.task enable row level security;
alter table task.task force row level security;
create policy tenant_isolation on task.task
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

-- Aucune suppression : une tâche se termine, son historique reste.
grant usage on schema task to "${appUser}";
grant select, insert, update on task.task to "${appUser}";
