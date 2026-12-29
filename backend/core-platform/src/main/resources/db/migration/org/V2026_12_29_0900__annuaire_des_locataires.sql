-- Annuaire public des locataires (§5.12, ADR-0042) : code → locataire, hors isolation. Seule porte de l'espace client
-- avant la connexion, dont l'adresse porte le code du locataire. Aucune donnée personnelle ; tenu à jour par un
-- déclencheur à la création d'un locataire.
create table org.tenant_directory (
    code      text primary key,
    tenant_id uuid not null unique references org.tenant (id)
);

comment on table org.tenant_directory is 'Code public du locataire → identifiant, lu sans locataire par l''espace client.';

-- Les locataires existants : org.tenant est sous isolation forcée, levée le temps de la recopie.
alter table org.tenant no force row level security;
insert into org.tenant_directory (code, tenant_id) select code, id from org.tenant;
alter table org.tenant force row level security;

create function org.tenant_directory_add() returns trigger language plpgsql as $$
begin
    insert into org.tenant_directory (code, tenant_id) values (new.code, new.id);
    return new;
end
$$;

create trigger tenant_directory_add after insert on org.tenant
    for each row execute function org.tenant_directory_add();

grant select on org.tenant_directory to "${appUser}";
