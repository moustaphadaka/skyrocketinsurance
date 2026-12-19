-- Données de développement (profil dev uniquement) : modèle tarifaire des trois versions 0.1 de démonstration
-- (§4.3) — variables, tables de décision, étapes par garantie et jeux de tests justes qui atteignent chaque
-- ligne de table et chaque facteur, pour que les sept contrôles passent. Tarifs fictifs, en GNF, hors taxes.
select set_config('app.tenant_id', '0193f6d0-0000-7000-8000-000000000001', true);

update product.product_version v
set definition = jsonb_set(v.definition, '{pricing}', $json$
{
  "variables": [
    {"code": "puissanceFiscale", "label": {"fr": "Puissance fiscale", "en": "Fiscal horsepower"}, "type": "NUMBER", "minimum": "1", "maximum": "50"},
    {"code": "energie", "label": {"fr": "Énergie", "en": "Fuel"}, "type": "TEXT", "values": ["ESSENCE", "DIESEL"]},
    {"code": "zone", "label": {"fr": "Zone de circulation", "en": "Driving area"}, "type": "TEXT", "values": ["CONAKRY", "INTERIEUR"]},
    {"code": "valeurVenale", "label": {"fr": "Valeur vénale", "en": "Market value"}, "type": "NUMBER", "minimum": "0"},
    {"code": "antivol", "label": {"fr": "Antivol agréé", "en": "Approved anti-theft device"}, "type": "BOOLEAN"}
  ],
  "tables": [
    {
      "code": "RC_BASE",
      "label": {"fr": "Prime RC de base", "en": "Base liability premium"},
      "hitPolicy": "UNIQUE",
      "inputs": ["puissanceFiscale", "energie"],
      "rows": [
        {"when": ["[1..8[", "ESSENCE"], "result": "100000"},
        {"when": ["[1..8[", "DIESEL"], "result": "110000"},
        {"when": [">= 8", "-"], "result": "150000"}
      ]
    },
    {
      "code": "TAUX_VOL",
      "hitPolicy": "FIRST",
      "inputs": ["antivol"],
      "rows": [
        {"when": ["true"], "result": "0.01"},
        {"when": ["-"], "result": "0.015"}
      ]
    }
  ],
  "coverages": [
    {
      "coverage": "RC",
      "steps": [
        {"type": "TABLE", "table": "RC_BASE", "into": "base"},
        {"type": "FORMULA", "into": "premium", "expression": "base * 1.0"},
        {"type": "COEFFICIENTS", "factors": [{"code": "ZONE_CONAKRY", "when": "zone == 'CONAKRY'", "factor": "1.2"}]},
        {"type": "FLOOR", "minimum": "50000"}
      ]
    },
    {"coverage": "DEFENSE_RECOURS", "steps": [{"type": "FORMULA", "into": "premium", "expression": "15000.0"}]},
    {"coverage": "BRIS_GLACES", "steps": [{"type": "FORMULA", "into": "premium", "expression": "25000.0"}]},
    {
      "coverage": "VOL",
      "steps": [
        {"type": "TABLE", "table": "TAUX_VOL", "into": "taux"},
        {"type": "FORMULA", "into": "premium", "expression": "valeurVenale * taux"},
        {"type": "FLOOR", "minimum": "30000"}
      ]
    },
    {"coverage": "DOMMAGES", "steps": [{"type": "FORMULA", "into": "premium", "expression": "valeurVenale * 0.03"}]}
  ],
  "tests": [
    {
      "code": "TIERS_CONAKRY",
      "label": {"fr": "Tiers, essence, Conakry", "en": "Third party, petrol, Conakry"},
      "plan": "TIERS",
      "inputs": {"puissanceFiscale": 7, "energie": "ESSENCE", "zone": "CONAKRY", "valeurVenale": 5000000, "antivol": false},
      "expected": {"coverages": {"RC": "120000", "DEFENSE_RECOURS": "15000"}, "total": "135000"}
    },
    {
      "code": "TIERS_PLUS_VOL",
      "plan": "TIERS_PLUS",
      "options": ["VOL"],
      "inputs": {"puissanceFiscale": 5, "energie": "DIESEL", "zone": "INTERIEUR", "valeurVenale": 8000000, "antivol": true},
      "expected": {"coverages": {"RC": "110000", "DEFENSE_RECOURS": "15000", "BRIS_GLACES": "25000", "VOL": "80000"}, "total": "230000"}
    },
    {
      "code": "TOUS_RISQUES",
      "plan": "TOUS_RISQUES",
      "inputs": {"puissanceFiscale": 10, "energie": "ESSENCE", "zone": "CONAKRY", "valeurVenale": 20000000, "antivol": false},
      "expected": {"coverages": {"RC": "180000", "DEFENSE_RECOURS": "15000", "BRIS_GLACES": "25000", "VOL": "300000", "DOMMAGES": "600000"}, "total": "1120000"},
      "tolerance": "1"
    }
  ]
}
$json$::jsonb)
from product.product p
where p.id = v.product_id and p.tenant_id = '0193f6d0-0000-7000-8000-000000000001'
  and p.code = 'AUTO-PART-GN' and v.number = '0.1';

update product.product_version v
set definition = jsonb_set(v.definition, '{pricing}', $json$
{
  "variables": [
    {
      "code": "cylindree",
      "label": {
        "fr": "Cylindrée (cm³)",
        "en": "Engine size (cc)"
      },
      "type": "NUMBER",
      "minimum": "0",
      "maximum": "2000"
    },
    {
      "code": "usage",
      "label": {
        "fr": "Usage",
        "en": "Use"
      },
      "type": "TEXT",
      "values": [
        "PRIVE",
        "TAXI"
      ]
    },
    {
      "code": "valeurVenale",
      "label": {
        "fr": "Valeur vénale",
        "en": "Market value"
      },
      "type": "NUMBER",
      "minimum": "0"
    }
  ],
  "tables": [
    {
      "code": "RC_2R",
      "label": {
        "fr": "Prime RC deux et trois roues",
        "en": "Two- and three-wheeler liability premium"
      },
      "hitPolicy": "UNIQUE",
      "inputs": [
        "cylindree",
        "usage"
      ],
      "rows": [
        {
          "when": [
            "< 125",
            "PRIVE"
          ],
          "result": "40000"
        },
        {
          "when": [
            "< 125",
            "TAXI"
          ],
          "result": "60000"
        },
        {
          "when": [
            ">= 125",
            "-"
          ],
          "result": "75000"
        }
      ]
    }
  ],
  "coverages": [
    {
      "coverage": "RC",
      "steps": [
        {
          "type": "TABLE",
          "table": "RC_2R",
          "into": "premium"
        }
      ]
    },
    {
      "coverage": "DEFENSE_RECOURS",
      "steps": [
        {
          "type": "FORMULA",
          "into": "premium",
          "expression": "5000.0"
        }
      ]
    },
    {
      "coverage": "INDIVIDUELLE_CONDUCTEUR",
      "steps": [
        {
          "type": "FORMULA",
          "into": "premium",
          "expression": "10000.0"
        }
      ]
    },
    {
      "coverage": "VOL",
      "steps": [
        {
          "type": "FORMULA",
          "into": "premium",
          "expression": "valeurVenale * 0.02"
        },
        {
          "type": "FLOOR",
          "minimum": "15000"
        }
      ]
    }
  ],
  "tests": [
    {
      "code": "TIERS_PRIVE",
      "label": {
        "fr": "Tiers, moins de 125 cm³, usage privé",
        "en": "Third party, under 125 cc, private use"
      },
      "plan": "TIERS",
      "inputs": {
        "cylindree": 110,
        "usage": "PRIVE",
        "valeurVenale": 4000000
      },
      "expected": {
        "coverages": {
          "RC": "40000",
          "DEFENSE_RECOURS": "5000"
        },
        "total": "45000"
      }
    },
    {
      "code": "TIERS_PLUS_TAXI_VOL",
      "label": {
        "fr": "Tiers plus, taxi-moto, vol en option",
        "en": "Third party plus, motorbike taxi, theft option"
      },
      "plan": "TIERS_PLUS",
      "options": [
        "VOL"
      ],
      "inputs": {
        "cylindree": 100,
        "usage": "TAXI",
        "valeurVenale": 5000000
      },
      "expected": {
        "coverages": {
          "RC": "60000",
          "DEFENSE_RECOURS": "5000",
          "INDIVIDUELLE_CONDUCTEUR": "10000",
          "VOL": "100000"
        },
        "total": "175000"
      }
    },
    {
      "code": "TIERS_PLUS_GROSSE_CYLINDREE",
      "label": {
        "fr": "Tiers plus, 250 cm³, vol au minimum",
        "en": "Third party plus, 250 cc, minimum theft premium"
      },
      "plan": "TIERS_PLUS",
      "options": [
        "VOL"
      ],
      "inputs": {
        "cylindree": 250,
        "usage": "PRIVE",
        "valeurVenale": 500000
      },
      "expected": {
        "coverages": {
          "RC": "75000",
          "DEFENSE_RECOURS": "5000",
          "INDIVIDUELLE_CONDUCTEUR": "10000",
          "VOL": "15000"
        },
        "total": "105000"
      }
    }
  ]
}
$json$::jsonb)
from product.product p
where p.id = v.product_id and p.tenant_id = '0193f6d0-0000-7000-8000-000000000001'
  and p.code = 'DEUX-TROIS-ROUES-GN' and v.number = '0.1';

update product.product_version v
set definition = jsonb_set(v.definition, '{pricing}', $json$
{
  "variables": [
    {
      "code": "surface",
      "label": {
        "fr": "Surface habitable (m²)",
        "en": "Living area (m²)"
      },
      "type": "NUMBER",
      "minimum": "10",
      "maximum": "1000"
    },
    {
      "code": "typeLogement",
      "label": {
        "fr": "Type de logement",
        "en": "Dwelling type"
      },
      "type": "TEXT",
      "values": [
        "APPARTEMENT",
        "MAISON"
      ]
    },
    {
      "code": "capitalMobilier",
      "label": {
        "fr": "Capital mobilier",
        "en": "Contents sum insured"
      },
      "type": "NUMBER",
      "minimum": "0"
    }
  ],
  "tables": [
    {
      "code": "INCENDIE_BASE",
      "label": {
        "fr": "Prime incendie de base",
        "en": "Base fire premium"
      },
      "hitPolicy": "FIRST",
      "inputs": [
        "typeLogement"
      ],
      "rows": [
        {
          "when": [
            "MAISON"
          ],
          "result": "30000"
        },
        {
          "when": [
            "-"
          ],
          "result": "20000"
        }
      ]
    },
    {
      "code": "MAJORATION_SURFACE",
      "label": {
        "fr": "Majoration de surface",
        "en": "Area surcharge"
      },
      "hitPolicy": "SUM",
      "inputs": [
        "surface"
      ],
      "rows": [
        {
          "when": [
            "> 100"
          ],
          "result": "5000"
        },
        {
          "when": [
            "> 200"
          ],
          "result": "5000"
        }
      ],
      "default": "0"
    }
  ],
  "coverages": [
    {
      "coverage": "RC_VIE_PRIVEE",
      "steps": [
        {
          "type": "FORMULA",
          "into": "premium",
          "expression": "12000.0"
        }
      ]
    },
    {
      "coverage": "INCENDIE",
      "steps": [
        {
          "type": "TABLE",
          "table": "INCENDIE_BASE",
          "into": "base"
        },
        {
          "type": "TABLE",
          "table": "MAJORATION_SURFACE",
          "into": "majoration"
        },
        {
          "type": "FORMULA",
          "into": "premium",
          "expression": "base + majoration"
        }
      ]
    },
    {
      "coverage": "DEGATS_DES_EAUX",
      "steps": [
        {
          "type": "FORMULA",
          "into": "premium",
          "expression": "8000.0"
        },
        {
          "type": "COEFFICIENTS",
          "factors": [
            {
              "code": "MAISON",
              "when": "typeLogement == 'MAISON'",
              "factor": "1.5"
            }
          ]
        }
      ]
    },
    {
      "coverage": "VOL",
      "steps": [
        {
          "type": "FORMULA",
          "into": "premium",
          "expression": "capitalMobilier * 0.01"
        },
        {
          "type": "FLOOR",
          "minimum": "10000"
        }
      ]
    },
    {
      "coverage": "DOMMAGES_ELECTRIQUES",
      "steps": [
        {
          "type": "FORMULA",
          "into": "premium",
          "expression": "6000.0"
        }
      ]
    },
    {
      "coverage": "ASSISTANCE",
      "steps": [
        {
          "type": "FORMULA",
          "into": "premium",
          "expression": "5000.0"
        }
      ]
    }
  ],
  "tests": [
    {
      "code": "ESSENTIELLE_APPARTEMENT",
      "label": {
        "fr": "Essentielle, appartement de 80 m²",
        "en": "Essential, 80 m² flat"
      },
      "plan": "ESSENTIELLE",
      "inputs": {
        "surface": 80,
        "typeLogement": "APPARTEMENT",
        "capitalMobilier": 2000000
      },
      "expected": {
        "coverages": {
          "RC_VIE_PRIVEE": "12000",
          "INCENDIE": "20000",
          "DEGATS_DES_EAUX": "8000"
        },
        "total": "40000"
      }
    },
    {
      "code": "ESSENTIELLE_MAISON_ASSISTANCE",
      "label": {
        "fr": "Essentielle, maison de 150 m², assistance en option",
        "en": "Essential, 150 m² house, assistance option"
      },
      "plan": "ESSENTIELLE",
      "options": [
        "ASSISTANCE"
      ],
      "inputs": {
        "surface": 150,
        "typeLogement": "MAISON",
        "capitalMobilier": 3000000
      },
      "expected": {
        "coverages": {
          "RC_VIE_PRIVEE": "12000",
          "INCENDIE": "35000",
          "DEGATS_DES_EAUX": "12000",
          "ASSISTANCE": "5000"
        },
        "total": "64000"
      }
    },
    {
      "code": "CONFORT_GRANDE_MAISON",
      "label": {
        "fr": "Confort, maison de 250 m²",
        "en": "Comfort, 250 m² house"
      },
      "plan": "CONFORT",
      "inputs": {
        "surface": 250,
        "typeLogement": "MAISON",
        "capitalMobilier": 5000000
      },
      "expected": {
        "coverages": {
          "RC_VIE_PRIVEE": "12000",
          "INCENDIE": "40000",
          "DEGATS_DES_EAUX": "12000",
          "VOL": "50000",
          "DOMMAGES_ELECTRIQUES": "6000",
          "ASSISTANCE": "5000"
        },
        "total": "125000"
      }
    }
  ]
}
$json$::jsonb)
from product.product p
where p.id = v.product_id and p.tenant_id = '0193f6d0-0000-7000-8000-000000000001'
  and p.code = 'MRH-GN' and v.number = '0.1';
