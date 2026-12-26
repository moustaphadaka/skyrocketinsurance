-- Corrections des agents dans la console de revue (§7.7) : valeur lue par le modèle et valeur corrigée, pour le jeu
-- d'évaluation et la recalibration (§7.8). Une ligne par champ changé ; jamais modifiée.
create table docai.correction (
    id              uuid        primary key default uuidv7(),
    tenant_id       uuid        not null references org.tenant (id),
    piece_id        uuid        not null references docai.piece (id),
    document_type   text        not null,
    field           text        not null check (char_length(field) between 1 and 64),
    model_value     text,
    corrected_value text,
    model           text,
    schema_version  text,
    corrected_by    text        not null,
    corrected_at    timestamptz not null
);
create index correction_piece on docai.correction (tenant_id, piece_id);

alter table docai.correction enable row level security;
alter table docai.correction force row level security;
create policy tenant_isolation on docai.correction
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

grant select, insert on docai.correction to "${appUser}";
