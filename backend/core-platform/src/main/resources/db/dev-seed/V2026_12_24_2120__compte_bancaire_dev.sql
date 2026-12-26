-- Compte bancaire fictif de SkyRocket Guinée (§5.4, ADR-0037) : dépôt des espèces de caisse, virements et chèques
-- des clients. Le code de compte n'existe dans aucune banque.
select set_config('app.tenant_id', '0193f6d0-0000-7000-8000-000000000001', true);

insert into billing.merchant_account (tenant_id, method, holder_kind, holder_name, account_code) values
    ('0193f6d0-0000-7000-8000-000000000001', 'BANK', 'DISTRIBUTOR', 'SkyRocket Guinée', 'GN-BANK-DEV-0001');
