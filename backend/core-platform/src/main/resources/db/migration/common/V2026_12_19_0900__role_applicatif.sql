-- Rôle applicatif (§8.6) : l'application se connecte avec un rôle qui ne possède aucune table,
-- n'est pas superutilisateur et ne contourne pas l'isolation des lignes (RLS). Les migrations,
-- elles, s'exécutent avec le rôle propriétaire.
--
-- En développement et en test, le rôle est créé ici ; en production, il est provisionné par
-- l'infrastructure et cette migration se contente de vérifier qu'il n'a aucun privilège interdit.
do $$
begin
    if not exists (select 1 from pg_roles where rolname = '${appUser}') then
        create role "${appUser}" login password '${appPassword}'
            nosuperuser nocreatedb nocreaterole noreplication nobypassrls;
    elsif exists (select 1 from pg_roles
                  where rolname = '${appUser}' and (rolsuper or rolbypassrls or rolcreaterole)) then
        raise exception 'Le rôle applicatif % ne doit être ni superutilisateur, ni dispensé de RLS, ni créateur de rôles',
            '${appUser}';
    end if;
end
$$;
