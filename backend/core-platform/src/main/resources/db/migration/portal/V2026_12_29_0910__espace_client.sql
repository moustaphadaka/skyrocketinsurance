-- Espace client (§5.12, ADR-0042) : connexion des clients par code à usage unique et appareils de confiance.
create schema portal;

grant usage on schema portal to "${appUser}";
