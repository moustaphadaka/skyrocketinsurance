-- Compte marchand Orange Money fictif de SkyRocket Guinée (§5.4) : le distributeur encaisse les primes de ses
-- devis. Le code de compte n'existe chez aucun opérateur ; en développement, le simulateur tient lieu d'Orange Money.
select set_config('app.tenant_id', '0193f6d0-0000-7000-8000-000000000001', true);

insert into billing.merchant_account (tenant_id, method, holder_kind, holder_name, account_code) values
    ('0193f6d0-0000-7000-8000-000000000001', 'ORANGE_MONEY', 'DISTRIBUTOR', 'SkyRocket Guinée', 'OM-GN-DEV-0001');
