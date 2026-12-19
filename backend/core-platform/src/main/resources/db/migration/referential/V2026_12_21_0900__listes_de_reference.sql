-- Référentiels communs (§11.5) sous forme de listes de codes : une liste (définition, attributs déclarés),
-- ses portées (une par juridiction, avec statut de validation et révision) et ses éléments (code, parent,
-- libellés bilingues, attributs, validité). Communs à tous les locataires : pas d'isolation par locataire.
-- Seule l'administration de la plateforme les modifie (rôle PLATFORM_ADMIN), en remplaçant les éléments
-- d'une portée depuis un classeur Excel (ADR-0026).
create table referential.code_list (
    id             uuid primary key,
    code           text not null unique check (code ~ '^[A-Z][A-Z0-9_]*$'),
    label_fr       text not null,
    label_en       text not null,
    description_fr text,
    description_en text,
    parent_list    text references referential.code_list (code),
    attributes     jsonb not null default '[]'::jsonb check (jsonb_typeof(attributes) = 'array'),
    sort_order     integer not null unique check (sort_order > 0)
);

comment on column referential.code_list.parent_list is 'Liste des parents des éléments : la liste elle-même (hiérarchie) ou une autre (marque d''un modèle).';
comment on column referential.code_list.attributes is 'Attributs déclarés : [{code, type (TEXT, NUMBER, DATE, BOOLEAN), labelFr, labelEn, required}].';

create table referential.code_list_scope (
    list_code    text not null references referential.code_list (code),
    jurisdiction text not null check (jurisdiction ~ '^([A-Z]{2}|\*)$'),
    status       text not null check (status in ('VALIDATED', 'TO_VALIDATE')),
    source_fr    text,
    revision     bigint not null default 1 check (revision > 0),
    updated_at   timestamptz not null default now(),
    primary key (list_code, jurisdiction)
);

comment on column referential.code_list_scope.jurisdiction is 'Code pays ISO 3166-1, ou * pour une liste commune à toutes les juridictions.';
comment on column referential.code_list_scope.status is 'TO_VALIDATE : contenu provisoire, à faire vérifier avant la production (§11.3, aucune valeur présumée).';

create table referential.code_list_item (
    list_code    text not null,
    jurisdiction text not null,
    code         text not null check (code ~ '^[A-Z0-9][A-Z0-9_-]*$' and length(code) <= 40),
    parent_list  text,
    parent_code  text,
    label_fr     text not null check (length(label_fr) between 1 and 200),
    label_en     text not null check (length(label_en) between 1 and 200),
    attributes   jsonb not null default '{}'::jsonb check (jsonb_typeof(attributes) = 'object'),
    valid_from   date,
    valid_to     date,
    sort_order   integer not null check (sort_order > 0),
    search_text  text generated always as (lower(translate(code || ' ' || label_fr || ' ' || label_en,
                     'ÀÁÂÄÃÉÈÊËÍÌÎÏÓÒÔÖÕÚÙÛÜÇÑàáâäãéèêëíìîïóòôöõúùûüçñ',
                     'AAAAAEEEEIIIIOOOOOUUUUCNaaaaaeeeeiiiiooooouuuucn'))) stored,
    primary key (list_code, jurisdiction, code),
    unique (list_code, jurisdiction, sort_order) deferrable initially deferred,
    foreign key (list_code, jurisdiction) references referential.code_list_scope (list_code, jurisdiction),
    foreign key (parent_list, jurisdiction, parent_code)
        references referential.code_list_item (list_code, jurisdiction, code) deferrable initially deferred,
    check ((parent_list is null) = (parent_code is null)),
    check (valid_to is null or valid_from is null or valid_from <= valid_to)
);

create index code_list_item_parent on referential.code_list_item (list_code, jurisdiction, parent_code, sort_order);

insert into referential.code_list (id, code, label_fr, label_en, description_fr, description_en, parent_list, attributes, sort_order) values ('7dd202b7-af4b-5d62-885c-b48a81f06571', 'ADMIN_DIVISION', 'Découpage administratif', 'Administrative divisions', 'Régions, préfectures et communes ; pour la Guinée, les 8 régions administratives, les 33 préfectures et les 5 communes de Conakry.', 'Regions, prefectures and municipalities.', null, '[{"code": "level", "type": "TEXT", "labelFr": "Niveau", "labelEn": "Level", "required": true}]'::jsonb, 10);
insert into referential.code_list (id, code, label_fr, label_en, description_fr, description_en, parent_list, attributes, sort_order) values ('1ade470b-2e3d-5ea2-b75f-12e2c2c92c7b', 'USAGE_CATEGORY', 'Catégories d''usage', 'Usage categories', 'Usage déclaré du véhicule, facteur tarifaire et critère d''éligibilité.', 'Declared use of the vehicle, a rating factor and an eligibility criterion.', null, '[]'::jsonb, 20);
insert into referential.code_list (id, code, label_fr, label_en, description_fr, description_en, parent_list, attributes, sort_order) values ('7c67e713-8261-537e-97f0-8c2013cf0640', 'VEHICLE_KIND', 'Genres de véhicules', 'Vehicle kinds', 'Genre porté sur la carte grise.', 'Kind shown on the registration certificate.', null, '[]'::jsonb, 30);
insert into referential.code_list (id, code, label_fr, label_en, description_fr, description_en, parent_list, attributes, sort_order) values ('e6e7856d-dac7-5d56-8ad2-c979b30b743e', 'VEHICLE_MAKE', 'Marques de véhicules', 'Vehicle makes', null, null, null, '[]'::jsonb, 40);
insert into referential.code_list (id, code, label_fr, label_en, description_fr, description_en, parent_list, attributes, sort_order) values ('4979f0d4-5d85-5d9a-a51c-3b34cd68e114', 'VEHICLE_MODEL', 'Modèles de véhicules', 'Vehicle models', 'Modèles par marque, avec genre et puissance fiscale usuelle.', 'Models by make, with usual kind and fiscal horsepower.', null, '[{"code": "kind", "type": "TEXT", "labelFr": "Genre", "labelEn": "Kind", "required": false}, {"code": "fiscalPower", "type": "NUMBER", "labelFr": "Puissance fiscale usuelle", "labelEn": "Usual fiscal horsepower", "required": false}]'::jsonb, 50);
insert into referential.code_list (id, code, label_fr, label_en, description_fr, description_en, parent_list, attributes, sort_order) values ('be4472cb-45f9-5caa-b46b-3828d47c8a8d', 'DOCUMENT_TYPE', 'Types de pièces', 'Document types', 'Pièces justificatives demandées à la souscription et au sinistre.', 'Supporting documents requested at underwriting and claims.', null, '[]'::jsonb, 60);
insert into referential.code_list (id, code, label_fr, label_en, description_fr, description_en, parent_list, attributes, sort_order) values ('3b8388b2-8ef7-57d3-a261-e088633156c7', 'HOLIDAY', 'Jours fériés', 'Public holidays', 'Les fêtes à date lunaire sont saisies chaque année.', 'Lunar-calendar holidays are entered every year.', null, '[{"code": "date", "type": "DATE", "labelFr": "Date", "labelEn": "Date", "required": true}]'::jsonb, 70);
update referential.code_list set parent_list = 'ADMIN_DIVISION' where code = 'ADMIN_DIVISION';
update referential.code_list set parent_list = 'VEHICLE_MAKE' where code = 'VEHICLE_MODEL';
insert into referential.code_list_scope (list_code, jurisdiction, status, source_fr) values ('ADMIN_DIVISION', 'GN', 'TO_VALIDATE', 'Découpage administratif en vigueur à vérifier auprès de l''Institut national de la statistique.');
insert into referential.code_list_scope (list_code, jurisdiction, status, source_fr) values ('USAGE_CATEGORY', 'GN', 'TO_VALIDATE', 'Usages des produits du P0 (§4.6) ; structure à aligner sur le tarif officiel.');
insert into referential.code_list_scope (list_code, jurisdiction, status, source_fr) values ('VEHICLE_KIND', 'GN', 'TO_VALIDATE', 'Genres usuels des cartes grises ; liste à vérifier.');
insert into referential.code_list_scope (list_code, jurisdiction, status, source_fr) values ('VEHICLE_MAKE', '*', 'TO_VALIDATE', 'Liste de départ, à compléter.');
insert into referential.code_list_scope (list_code, jurisdiction, status, source_fr) values ('DOCUMENT_TYPE', '*', 'TO_VALIDATE', 'Pièces citées au §4.1 et au §7.3 ; règles par pièce à définir.');
insert into referential.code_list_scope (list_code, jurisdiction, status, source_fr) values ('HOLIDAY', 'GN', 'TO_VALIDATE', 'Fêtes à date fixe de 2027 ; fêtes à date lunaire (Korité, Tabaski, Maouloud) et lundi de Pâques à saisir.');
insert into referential.code_list_item (list_code, jurisdiction, code, parent_list, parent_code, label_fr, label_en, attributes, sort_order) values
    ('ADMIN_DIVISION', 'GN', 'R-BOKE', null, null, 'Boké', 'Boké', '{"level": "REGION"}'::jsonb, 10),
    ('ADMIN_DIVISION', 'GN', 'R-CONAKRY', null, null, 'Conakry', 'Conakry', '{"level": "REGION"}'::jsonb, 20),
    ('ADMIN_DIVISION', 'GN', 'R-FARANAH', null, null, 'Faranah', 'Faranah', '{"level": "REGION"}'::jsonb, 30),
    ('ADMIN_DIVISION', 'GN', 'R-KANKAN', null, null, 'Kankan', 'Kankan', '{"level": "REGION"}'::jsonb, 40),
    ('ADMIN_DIVISION', 'GN', 'R-KINDIA', null, null, 'Kindia', 'Kindia', '{"level": "REGION"}'::jsonb, 50),
    ('ADMIN_DIVISION', 'GN', 'R-LABE', null, null, 'Labé', 'Labé', '{"level": "REGION"}'::jsonb, 60),
    ('ADMIN_DIVISION', 'GN', 'R-MAMOU', null, null, 'Mamou', 'Mamou', '{"level": "REGION"}'::jsonb, 70),
    ('ADMIN_DIVISION', 'GN', 'R-NZEREKORE', null, null, 'Nzérékoré', 'Nzérékoré', '{"level": "REGION"}'::jsonb, 80),
    ('ADMIN_DIVISION', 'GN', 'P-BOFFA', 'ADMIN_DIVISION', 'R-BOKE', 'Boffa', 'Boffa', '{"level": "PREFECTURE"}'::jsonb, 90),
    ('ADMIN_DIVISION', 'GN', 'P-BOKE', 'ADMIN_DIVISION', 'R-BOKE', 'Boké', 'Boké', '{"level": "PREFECTURE"}'::jsonb, 100),
    ('ADMIN_DIVISION', 'GN', 'P-FRIA', 'ADMIN_DIVISION', 'R-BOKE', 'Fria', 'Fria', '{"level": "PREFECTURE"}'::jsonb, 110),
    ('ADMIN_DIVISION', 'GN', 'P-GAOUAL', 'ADMIN_DIVISION', 'R-BOKE', 'Gaoual', 'Gaoual', '{"level": "PREFECTURE"}'::jsonb, 120),
    ('ADMIN_DIVISION', 'GN', 'P-KOUNDARA', 'ADMIN_DIVISION', 'R-BOKE', 'Koundara', 'Koundara', '{"level": "PREFECTURE"}'::jsonb, 130),
    ('ADMIN_DIVISION', 'GN', 'C-KALOUM', 'ADMIN_DIVISION', 'R-CONAKRY', 'Kaloum', 'Kaloum', '{"level": "COMMUNE"}'::jsonb, 140),
    ('ADMIN_DIVISION', 'GN', 'C-DIXINN', 'ADMIN_DIVISION', 'R-CONAKRY', 'Dixinn', 'Dixinn', '{"level": "COMMUNE"}'::jsonb, 150),
    ('ADMIN_DIVISION', 'GN', 'C-MATAM', 'ADMIN_DIVISION', 'R-CONAKRY', 'Matam', 'Matam', '{"level": "COMMUNE"}'::jsonb, 160),
    ('ADMIN_DIVISION', 'GN', 'C-RATOMA', 'ADMIN_DIVISION', 'R-CONAKRY', 'Ratoma', 'Ratoma', '{"level": "COMMUNE"}'::jsonb, 170),
    ('ADMIN_DIVISION', 'GN', 'C-MATOTO', 'ADMIN_DIVISION', 'R-CONAKRY', 'Matoto', 'Matoto', '{"level": "COMMUNE"}'::jsonb, 180),
    ('ADMIN_DIVISION', 'GN', 'P-DABOLA', 'ADMIN_DIVISION', 'R-FARANAH', 'Dabola', 'Dabola', '{"level": "PREFECTURE"}'::jsonb, 190),
    ('ADMIN_DIVISION', 'GN', 'P-DINGUIRAYE', 'ADMIN_DIVISION', 'R-FARANAH', 'Dinguiraye', 'Dinguiraye', '{"level": "PREFECTURE"}'::jsonb, 200),
    ('ADMIN_DIVISION', 'GN', 'P-FARANAH', 'ADMIN_DIVISION', 'R-FARANAH', 'Faranah', 'Faranah', '{"level": "PREFECTURE"}'::jsonb, 210),
    ('ADMIN_DIVISION', 'GN', 'P-KISSIDOUGOU', 'ADMIN_DIVISION', 'R-FARANAH', 'Kissidougou', 'Kissidougou', '{"level": "PREFECTURE"}'::jsonb, 220),
    ('ADMIN_DIVISION', 'GN', 'P-KANKAN', 'ADMIN_DIVISION', 'R-KANKAN', 'Kankan', 'Kankan', '{"level": "PREFECTURE"}'::jsonb, 230),
    ('ADMIN_DIVISION', 'GN', 'P-KEROUANE', 'ADMIN_DIVISION', 'R-KANKAN', 'Kérouané', 'Kérouané', '{"level": "PREFECTURE"}'::jsonb, 240),
    ('ADMIN_DIVISION', 'GN', 'P-KOUROUSSA', 'ADMIN_DIVISION', 'R-KANKAN', 'Kouroussa', 'Kouroussa', '{"level": "PREFECTURE"}'::jsonb, 250),
    ('ADMIN_DIVISION', 'GN', 'P-MANDIANA', 'ADMIN_DIVISION', 'R-KANKAN', 'Mandiana', 'Mandiana', '{"level": "PREFECTURE"}'::jsonb, 260),
    ('ADMIN_DIVISION', 'GN', 'P-SIGUIRI', 'ADMIN_DIVISION', 'R-KANKAN', 'Siguiri', 'Siguiri', '{"level": "PREFECTURE"}'::jsonb, 270),
    ('ADMIN_DIVISION', 'GN', 'P-COYAH', 'ADMIN_DIVISION', 'R-KINDIA', 'Coyah', 'Coyah', '{"level": "PREFECTURE"}'::jsonb, 280),
    ('ADMIN_DIVISION', 'GN', 'P-DUBREKA', 'ADMIN_DIVISION', 'R-KINDIA', 'Dubréka', 'Dubréka', '{"level": "PREFECTURE"}'::jsonb, 290),
    ('ADMIN_DIVISION', 'GN', 'P-FORECARIAH', 'ADMIN_DIVISION', 'R-KINDIA', 'Forécariah', 'Forécariah', '{"level": "PREFECTURE"}'::jsonb, 300),
    ('ADMIN_DIVISION', 'GN', 'P-KINDIA', 'ADMIN_DIVISION', 'R-KINDIA', 'Kindia', 'Kindia', '{"level": "PREFECTURE"}'::jsonb, 310),
    ('ADMIN_DIVISION', 'GN', 'P-TELIMELE', 'ADMIN_DIVISION', 'R-KINDIA', 'Télimélé', 'Télimélé', '{"level": "PREFECTURE"}'::jsonb, 320),
    ('ADMIN_DIVISION', 'GN', 'P-KOUBIA', 'ADMIN_DIVISION', 'R-LABE', 'Koubia', 'Koubia', '{"level": "PREFECTURE"}'::jsonb, 330),
    ('ADMIN_DIVISION', 'GN', 'P-LABE', 'ADMIN_DIVISION', 'R-LABE', 'Labé', 'Labé', '{"level": "PREFECTURE"}'::jsonb, 340),
    ('ADMIN_DIVISION', 'GN', 'P-LELOUMA', 'ADMIN_DIVISION', 'R-LABE', 'Lélouma', 'Lélouma', '{"level": "PREFECTURE"}'::jsonb, 350),
    ('ADMIN_DIVISION', 'GN', 'P-MALI', 'ADMIN_DIVISION', 'R-LABE', 'Mali', 'Mali', '{"level": "PREFECTURE"}'::jsonb, 360),
    ('ADMIN_DIVISION', 'GN', 'P-TOUGUE', 'ADMIN_DIVISION', 'R-LABE', 'Tougué', 'Tougué', '{"level": "PREFECTURE"}'::jsonb, 370),
    ('ADMIN_DIVISION', 'GN', 'P-DALABA', 'ADMIN_DIVISION', 'R-MAMOU', 'Dalaba', 'Dalaba', '{"level": "PREFECTURE"}'::jsonb, 380),
    ('ADMIN_DIVISION', 'GN', 'P-MAMOU', 'ADMIN_DIVISION', 'R-MAMOU', 'Mamou', 'Mamou', '{"level": "PREFECTURE"}'::jsonb, 390),
    ('ADMIN_DIVISION', 'GN', 'P-PITA', 'ADMIN_DIVISION', 'R-MAMOU', 'Pita', 'Pita', '{"level": "PREFECTURE"}'::jsonb, 400),
    ('ADMIN_DIVISION', 'GN', 'P-BEYLA', 'ADMIN_DIVISION', 'R-NZEREKORE', 'Beyla', 'Beyla', '{"level": "PREFECTURE"}'::jsonb, 410),
    ('ADMIN_DIVISION', 'GN', 'P-GUECKEDOU', 'ADMIN_DIVISION', 'R-NZEREKORE', 'Guéckédou', 'Guéckédou', '{"level": "PREFECTURE"}'::jsonb, 420),
    ('ADMIN_DIVISION', 'GN', 'P-LOLA', 'ADMIN_DIVISION', 'R-NZEREKORE', 'Lola', 'Lola', '{"level": "PREFECTURE"}'::jsonb, 430),
    ('ADMIN_DIVISION', 'GN', 'P-MACENTA', 'ADMIN_DIVISION', 'R-NZEREKORE', 'Macenta', 'Macenta', '{"level": "PREFECTURE"}'::jsonb, 440),
    ('ADMIN_DIVISION', 'GN', 'P-NZEREKORE', 'ADMIN_DIVISION', 'R-NZEREKORE', 'Nzérékoré', 'Nzérékoré', '{"level": "PREFECTURE"}'::jsonb, 450),
    ('ADMIN_DIVISION', 'GN', 'P-YOMOU', 'ADMIN_DIVISION', 'R-NZEREKORE', 'Yomou', 'Yomou', '{"level": "PREFECTURE"}'::jsonb, 460),
    ('USAGE_CATEGORY', 'GN', 'PROMENADE_AFFAIRES', null, null, 'Promenade et affaires', 'Private and business use', '{}'::jsonb, 10),
    ('USAGE_CATEGORY', 'GN', 'DEUX_ROUES_PRIVE', null, null, 'Deux et trois-roues, usage privé', 'Two- and three-wheelers, private use', '{}'::jsonb, 20),
    ('USAGE_CATEGORY', 'GN', 'DEUX_ROUES_LIVRAISON', null, null, 'Deux et trois-roues, livraison', 'Two- and three-wheelers, delivery', '{}'::jsonb, 30),
    ('USAGE_CATEGORY', 'GN', 'TAXI_MOTO', null, null, 'Taxi-moto', 'Motorcycle taxi', '{}'::jsonb, 40),
    ('VEHICLE_KIND', 'GN', 'VP', null, null, 'Voiture particulière', 'Passenger car', '{}'::jsonb, 10),
    ('VEHICLE_KIND', 'GN', 'VU', null, null, 'Véhicule utilitaire', 'Utility vehicle', '{}'::jsonb, 20),
    ('VEHICLE_KIND', 'GN', 'MOTO', null, null, 'Motocyclette', 'Motorcycle', '{}'::jsonb, 30),
    ('VEHICLE_KIND', 'GN', 'TRICYCLE', null, null, 'Tricycle à moteur', 'Motor tricycle', '{}'::jsonb, 40),
    ('VEHICLE_MAKE', '*', 'TOYOTA', null, null, 'Toyota', 'Toyota', '{}'::jsonb, 10),
    ('VEHICLE_MAKE', '*', 'HYUNDAI', null, null, 'Hyundai', 'Hyundai', '{}'::jsonb, 20),
    ('VEHICLE_MAKE', '*', 'KIA', null, null, 'Kia', 'Kia', '{}'::jsonb, 30),
    ('VEHICLE_MAKE', '*', 'NISSAN', null, null, 'Nissan', 'Nissan', '{}'::jsonb, 40),
    ('VEHICLE_MAKE', '*', 'MITSUBISHI', null, null, 'Mitsubishi', 'Mitsubishi', '{}'::jsonb, 50),
    ('VEHICLE_MAKE', '*', 'SUZUKI', null, null, 'Suzuki', 'Suzuki', '{}'::jsonb, 60),
    ('VEHICLE_MAKE', '*', 'HONDA', null, null, 'Honda', 'Honda', '{}'::jsonb, 70),
    ('VEHICLE_MAKE', '*', 'ISUZU', null, null, 'Isuzu', 'Isuzu', '{}'::jsonb, 80),
    ('VEHICLE_MAKE', '*', 'MERCEDES_BENZ', null, null, 'Mercedes-Benz', 'Mercedes-Benz', '{}'::jsonb, 90),
    ('VEHICLE_MAKE', '*', 'PEUGEOT', null, null, 'Peugeot', 'Peugeot', '{}'::jsonb, 100),
    ('VEHICLE_MAKE', '*', 'RENAULT', null, null, 'Renault', 'Renault', '{}'::jsonb, 110),
    ('VEHICLE_MAKE', '*', 'FORD', null, null, 'Ford', 'Ford', '{}'::jsonb, 120),
    ('VEHICLE_MAKE', '*', 'VOLKSWAGEN', null, null, 'Volkswagen', 'Volkswagen', '{}'::jsonb, 130),
    ('VEHICLE_MAKE', '*', 'YAMAHA', null, null, 'Yamaha', 'Yamaha', '{}'::jsonb, 140),
    ('VEHICLE_MAKE', '*', 'BAJAJ', null, null, 'Bajaj', 'Bajaj', '{}'::jsonb, 150),
    ('VEHICLE_MAKE', '*', 'TVS', null, null, 'TVS', 'TVS', '{}'::jsonb, 160),
    ('VEHICLE_MAKE', '*', 'HAOJUE', null, null, 'Haojue', 'Haojue', '{}'::jsonb, 170),
    ('DOCUMENT_TYPE', '*', 'IDENTITY_CARD', null, null, 'Carte nationale d''identité', 'National identity card', '{}'::jsonb, 10),
    ('DOCUMENT_TYPE', '*', 'PASSPORT', null, null, 'Passeport', 'Passport', '{}'::jsonb, 20),
    ('DOCUMENT_TYPE', '*', 'DRIVING_LICENCE', null, null, 'Permis de conduire', 'Driving licence', '{}'::jsonb, 30),
    ('DOCUMENT_TYPE', '*', 'VEHICLE_REGISTRATION', null, null, 'Carte grise ou certificat d''immatriculation', 'Vehicle registration certificate', '{}'::jsonb, 40),
    ('DOCUMENT_TYPE', '*', 'VEHICLE_PHOTOS', null, null, 'Photos du véhicule', 'Vehicle photos', '{}'::jsonb, 50),
    ('DOCUMENT_TYPE', '*', 'GROUP_MEMBERSHIP_CARD', null, null, 'Carte de membre d''un groupement', 'Driver group membership card', '{}'::jsonb, 60),
    ('HOLIDAY', 'GN', 'NOUVEL_AN_2027', null, null, 'Jour de l''An', 'New Year''s Day', '{"date": "2027-01-01"}'::jsonb, 10),
    ('HOLIDAY', 'GN', 'FETE_TRAVAIL_2027', null, null, 'Fête du Travail', 'Labour Day', '{"date": "2027-05-01"}'::jsonb, 20),
    ('HOLIDAY', 'GN', 'JOURNEE_AFRIQUE_2027', null, null, 'Journée de l''Afrique', 'Africa Day', '{"date": "2027-05-25"}'::jsonb, 30),
    ('HOLIDAY', 'GN', 'ASSOMPTION_2027', null, null, 'Assomption', 'Assumption Day', '{"date": "2027-08-15"}'::jsonb, 40),
    ('HOLIDAY', 'GN', 'INDEPENDANCE_2027', null, null, 'Fête de l''Indépendance', 'Independence Day', '{"date": "2027-10-02"}'::jsonb, 50),
    ('HOLIDAY', 'GN', 'TOUSSAINT_2027', null, null, 'Toussaint', 'All Saints'' Day', '{"date": "2027-11-01"}'::jsonb, 60),
    ('HOLIDAY', 'GN', 'NOEL_2027', null, null, 'Noël', 'Christmas Day', '{"date": "2027-12-25"}'::jsonb, 70);

grant select on referential.code_list, referential.code_list_scope, referential.code_list_item to "${appUser}";
grant insert, update, delete on referential.code_list_scope, referential.code_list_item to "${appUser}";
