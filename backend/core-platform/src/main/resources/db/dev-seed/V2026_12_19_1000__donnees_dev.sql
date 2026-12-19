-- Données de développement (profil dev uniquement) : le locataire SkyRocket et les trois produits
-- du P0 en version 0.1 publiée (§2, produits Guinée). Valeurs fictives.
--
-- Le locataire est posé pour la transaction : l'insertion respecte les politiques d'isolation même
-- si le rôle propriétaire n'est pas superutilisateur.
select set_config('app.tenant_id', '0193f6d0-0000-7000-8000-000000000001', true);

insert into org.tenant (id, code, name)
values ('0193f6d0-0000-7000-8000-000000000001', 'SKYROCKET', 'SkyRocket Insurance');

insert into product.product (tenant_id, code, line_of_business, jurisdiction, name) values
    ('0193f6d0-0000-7000-8000-000000000001', 'AUTO-PART-GN', 'AUTOMOBILE', 'GN',
     '{"fr": "Auto Particulier Guinée", "en": "Private Car Guinea"}'),
    ('0193f6d0-0000-7000-8000-000000000001', 'DEUX-TROIS-ROUES-GN', 'DEUX_TROIS_ROUES', 'GN',
     '{"fr": "Deux et trois roues Guinée", "en": "Two- and Three-Wheelers Guinea"}'),
    ('0193f6d0-0000-7000-8000-000000000001', 'MRH-GN', 'HABITATION', 'GN',
     '{"fr": "Multirisque Habitation Guinée", "en": "Home Insurance Guinea"}');

insert into product.product_version (tenant_id, product_id, number, status, commercial_start, published_at)
select tenant_id, id, '0.1', 'PUBLISHED', date '2027-09-01', timestamptz '2027-08-20 09:30:00+00'
from product.product
where tenant_id = '0193f6d0-0000-7000-8000-000000000001';
