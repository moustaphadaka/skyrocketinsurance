-- Espace client (§5.12, ADR-0042) : connexion des clients par code à usage unique et appareils de confiance.
create schema portal;

grant usage on schema portal to "${appUser}";

-- Défi de connexion : un par demande de code, pour un numéro connu ou non (même réponse, anti-énumération). Le code
-- n'est conservé qu'en condensat HMAC-SHA256 ; l'adresse du client aussi, pour la limite par adresse. Rempli en deux
-- temps : la demande (requête) puis la recherche du client et l'envoi (arrière-plan, resolved_at).
create table portal.sign_in_challenge (
    id          uuid        primary key default uuidv7(),
    tenant_id   uuid        not null references org.tenant (id),
    phone       text        not null check (phone ~ '^\+[1-9][0-9]{7,14}$'),
    code_hash   text        check (code_hash ~ '^[0-9a-f]{64}$'),
    ip_hash     text        not null check (ip_hash ~ '^[0-9a-f]{64}$'),
    status      text        not null default 'PENDING'
                            check (status in ('PENDING', 'VERIFIED', 'LOCKED', 'REPLACED')),
    attempts    integer     not null default 0 check (attempts >= 0),
    known       boolean     not null default false,
    channel     text        check (channel in ('SMS', 'WHATSAPP')),
    created_at  timestamptz not null,
    expires_at  timestamptz not null,
    resolved_at timestamptz,
    verified_at timestamptz
);

comment on column portal.sign_in_challenge.known is 'Vrai si au moins un client du locataire a ce téléphone principal.';

create index sign_in_challenge_by_phone on portal.sign_in_challenge (tenant_id, phone, created_at);
create index sign_in_challenge_by_address on portal.sign_in_challenge (tenant_id, ip_hash, created_at);

alter table portal.sign_in_challenge enable row level security;
alter table portal.sign_in_challenge force row level security;
create policy tenant_isolation on portal.sign_in_challenge
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

grant select, insert, update on portal.sign_in_challenge to "${appUser}";
