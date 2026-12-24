-- Données de développement (profil dev uniquement) : questionnaire d'Auto Particulier Guinée 0.1 (§5.1). Quatre
-- étapes : le besoin (usage, souhait d'une couverture vol), le véhicule, la circulation et les conditions de vente.
-- Chaque variable tarifaire est demandée par une question liée de même libellé ; la marque de l'antivol n'est posée
-- que si le véhicule en a un ; le transport rémunéré de personnes est une déclaration contractuelle sans effet sur le
-- tarif. Valeurs fictives.
select set_config('app.tenant_id', '0193f6d0-0000-7000-8000-000000000001', true);

update product.product_version v
set definition = jsonb_set(v.definition, '{questionnaire}', $json$
{
  "steps": [
    {"code": "BESOIN", "title": {"fr": "Votre besoin", "en": "Your needs"}, "purpose": "NEED"},
    {"code": "VEHICULE", "title": {"fr": "Le véhicule", "en": "The vehicle"}, "purpose": "RISK"},
    {"code": "CIRCULATION", "title": {"fr": "Circulation et usage", "en": "Driving and use"}, "purpose": "RISK"},
    {"code": "CONDITIONS", "title": {"fr": "Conditions de vente", "en": "Sale terms"}, "purpose": "SALE"}
  ],
  "questions": [
    {"code": "usage", "step": "BESOIN", "type": "LIST", "required": true,
     "label": {"fr": "Usage du véhicule", "en": "Vehicle use"},
     "options": [{"value": "PRIVE", "label": {"fr": "Usage privé", "en": "Private use"}},
                 {"value": "PROFESSIONNEL", "label": {"fr": "Usage professionnel", "en": "Business use"}}]},
    {"code": "protectionVol", "step": "BESOIN", "type": "BOOLEAN", "required": true,
     "label": {"fr": "Souhaitez-vous être couvert contre le vol ?", "en": "Do you want cover against theft?"},
     "help": {"fr": "La garantie Vol s’ajoute à la formule Tiers Plus.", "en": "Theft cover is added to the Third Party Plus plan."}},
    {"code": "puissanceFiscale", "step": "VEHICULE", "type": "NUMBER", "required": true, "contractual": true,
     "variable": "puissanceFiscale", "label": {"fr": "Puissance fiscale", "en": "Fiscal horsepower"}},
    {"code": "energie", "step": "VEHICULE", "type": "LIST", "required": true, "contractual": true, "variable": "energie",
     "label": {"fr": "Énergie", "en": "Fuel"},
     "options": [{"value": "ESSENCE", "label": {"fr": "Essence", "en": "Petrol"}},
                 {"value": "DIESEL", "label": {"fr": "Gazole", "en": "Diesel"}}]},
    {"code": "valeurVenale", "step": "VEHICULE", "type": "AMOUNT", "required": true, "contractual": true,
     "variable": "valeurVenale", "label": {"fr": "Valeur vénale", "en": "Market value"},
     "help": {"fr": "Valeur de remplacement du véhicule au jour de la souscription.",
              "en": "Replacement value of the vehicle on the day of subscription."}},
    {"code": "antivol", "step": "VEHICULE", "type": "BOOLEAN", "required": true, "contractual": true,
     "variable": "antivol", "label": {"fr": "Antivol agréé", "en": "Approved anti-theft device"}},
    {"code": "antivolMarque", "step": "VEHICULE", "type": "TEXT", "required": true, "contractual": true, "maxLength": 100,
     "label": {"fr": "Marque et modèle de l’antivol", "en": "Anti-theft device make and model"},
     "showIf": [{"question": "antivol", "values": [true]}]},
    {"code": "zone", "step": "CIRCULATION", "type": "LIST", "required": true, "contractual": true, "variable": "zone",
     "label": {"fr": "Zone de circulation", "en": "Driving area"},
     "options": [{"value": "CONAKRY", "label": {"fr": "Conakry", "en": "Conakry"}},
                 {"value": "INTERIEUR", "label": {"fr": "Intérieur du pays", "en": "Inland"}}]},
    {"code": "transportRemunere", "step": "CIRCULATION", "type": "BOOLEAN", "required": true, "contractual": true,
     "label": {"fr": "Le véhicule transporte-t-il des personnes contre rémunération ?",
               "en": "Does the vehicle carry passengers for payment?"}},
    {"code": "remise", "step": "CONDITIONS", "type": "NUMBER", "required": true, "contractual": false, "variable": "remise",
     "label": {"fr": "Remise commerciale (%)", "en": "Commercial discount (%)"},
     "help": {"fr": "Remise en pourcentage, en valeur négative (-10 pour 10 %), dans la limite de votre délégation.",
              "en": "Percentage discount as a negative value (-10 for 10%), within your delegation."}}
  ]
}
$json$::jsonb)
from product.product p
where p.id = v.product_id and p.tenant_id = '0193f6d0-0000-7000-8000-000000000001'
  and p.code = 'AUTO-PART-GN' and v.number = '0.1';
