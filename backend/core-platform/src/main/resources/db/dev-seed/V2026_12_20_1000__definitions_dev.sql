-- Données de développement (profil dev uniquement) : définitions complètes et bilingues des trois
-- versions 0.1 publiées (§2, produits Guinée), au format de DefinitionReader. Montants fictifs.
--
-- Ces versions sont antérieures au circuit de validation : ni empreinte figée ni visa ne sont posés.
select set_config('app.tenant_id', '0193f6d0-0000-7000-8000-000000000001', true);

update product.product_version v
set definition = $json$
{
  "name": {
    "fr": "Auto Particulier Guinée",
    "en": "Private Car Guinea"
  },
  "description": {
    "fr": "Assurance automobile des particuliers en Guinée : responsabilité civile obligatoire et garanties de dommages au choix.",
    "en": "Private motor insurance in Guinea: compulsory third-party liability and optional damage coverages."
  },
  "coverages": [
    {
      "code": "RC",
      "name": {
        "fr": "Responsabilité civile",
        "en": "Third-party liability"
      },
      "nature": "LIABILITY",
      "mandatoryByLaw": true,
      "taxCategory": "AUTO_RC",
      "regulatoryCode": "GN_AUTO_RC",
      "limits": [
        {
          "basis": "PER_CLAIM",
          "type": "UNLIMITED"
        }
      ],
      "deductibles": []
    },
    {
      "code": "DEFENSE_RECOURS",
      "name": {
        "fr": "Défense et recours",
        "en": "Legal defence and recovery"
      },
      "nature": "LEGAL_DEFENCE",
      "mandatoryByLaw": false,
      "taxCategory": "AUTO_DOMMAGES",
      "regulatoryCode": "GN_AUTO_DR",
      "limits": [
        {
          "basis": "PER_CLAIM",
          "type": "FIXED",
          "amount": {
            "amount": "1000000",
            "currency": "GNF"
          }
        }
      ],
      "deductibles": []
    },
    {
      "code": "BRIS_GLACES",
      "name": {
        "fr": "Bris de glaces",
        "en": "Glass breakage"
      },
      "nature": "GLASS_BREAKAGE",
      "mandatoryByLaw": false,
      "taxCategory": "AUTO_DOMMAGES",
      "regulatoryCode": "GN_AUTO_BG",
      "limits": [
        {
          "basis": "PER_CLAIM",
          "type": "FIXED",
          "amount": {
            "amount": "2000000",
            "currency": "GNF"
          }
        }
      ],
      "deductibles": [
        {
          "type": "FIXED",
          "amount": {
            "amount": "50000",
            "currency": "GNF"
          }
        }
      ]
    },
    {
      "code": "VOL",
      "name": {
        "fr": "Vol",
        "en": "Theft"
      },
      "nature": "THEFT",
      "mandatoryByLaw": false,
      "taxCategory": "AUTO_DOMMAGES",
      "regulatoryCode": "GN_AUTO_VOL",
      "limits": [
        {
          "basis": "PER_CLAIM",
          "type": "PERCENT_OF_SUM_INSURED",
          "percentage": "100"
        }
      ],
      "deductibles": [
        {
          "type": "PERCENT_OF_CLAIM",
          "percentage": "10",
          "minimum": {
            "amount": "250000",
            "currency": "GNF"
          }
        }
      ]
    },
    {
      "code": "DOMMAGES",
      "name": {
        "fr": "Dommages tous accidents",
        "en": "Own damage"
      },
      "nature": "OWN_DAMAGE",
      "mandatoryByLaw": false,
      "taxCategory": "AUTO_DOMMAGES",
      "regulatoryCode": "GN_AUTO_DTA",
      "limits": [
        {
          "basis": "PER_CLAIM",
          "type": "PERCENT_OF_SUM_INSURED",
          "percentage": "100"
        }
      ],
      "deductibles": [
        {
          "type": "PERCENT_OF_CLAIM",
          "percentage": "10",
          "minimum": {
            "amount": "250000",
            "currency": "GNF"
          }
        }
      ]
    }
  ],
  "plans": [
    {
      "code": "TIERS",
      "name": {
        "fr": "Tiers",
        "en": "Third party"
      },
      "coverages": [
        {
          "coverageCode": "RC",
          "inclusion": "INCLUDED"
        },
        {
          "coverageCode": "DEFENSE_RECOURS",
          "inclusion": "INCLUDED"
        }
      ]
    },
    {
      "code": "TIERS_PLUS",
      "name": {
        "fr": "Tiers Plus",
        "en": "Third party plus"
      },
      "coverages": [
        {
          "coverageCode": "RC",
          "inclusion": "INCLUDED"
        },
        {
          "coverageCode": "DEFENSE_RECOURS",
          "inclusion": "INCLUDED"
        },
        {
          "coverageCode": "BRIS_GLACES",
          "inclusion": "INCLUDED"
        },
        {
          "coverageCode": "VOL",
          "inclusion": "OPTIONAL"
        }
      ]
    },
    {
      "code": "TOUS_RISQUES",
      "name": {
        "fr": "Tous Risques",
        "en": "Comprehensive"
      },
      "coverages": [
        {
          "coverageCode": "RC",
          "inclusion": "INCLUDED"
        },
        {
          "coverageCode": "DEFENSE_RECOURS",
          "inclusion": "INCLUDED"
        },
        {
          "coverageCode": "BRIS_GLACES",
          "inclusion": "INCLUDED"
        },
        {
          "coverageCode": "VOL",
          "inclusion": "INCLUDED"
        },
        {
          "coverageCode": "DOMMAGES",
          "inclusion": "INCLUDED"
        }
      ]
    }
  ]
}
$json$::jsonb
from product.product p
where p.id = v.product_id and p.tenant_id = '0193f6d0-0000-7000-8000-000000000001'
  and p.code = 'AUTO-PART-GN' and v.number = '0.1';

update product.product_version v
set definition = $json$
{
  "name": {
    "fr": "Deux et trois roues Guinée",
    "en": "Two- and Three-Wheelers Guinea"
  },
  "description": {
    "fr": "Assurance des motos, scooters et tricycles en Guinée : responsabilité civile obligatoire, protection du conducteur et vol en option.",
    "en": "Insurance for motorcycles, scooters and tricycles in Guinea: compulsory third-party liability, rider protection and optional theft cover."
  },
  "coverages": [
    {
      "code": "RC",
      "name": {
        "fr": "Responsabilité civile",
        "en": "Third-party liability"
      },
      "nature": "LIABILITY",
      "mandatoryByLaw": true,
      "taxCategory": "AUTO_RC",
      "regulatoryCode": "GN_2R3R_RC",
      "limits": [
        {
          "basis": "PER_CLAIM",
          "type": "UNLIMITED"
        }
      ],
      "deductibles": []
    },
    {
      "code": "DEFENSE_RECOURS",
      "name": {
        "fr": "Défense et recours",
        "en": "Legal defence and recovery"
      },
      "nature": "LEGAL_DEFENCE",
      "mandatoryByLaw": false,
      "taxCategory": "AUTO_DOMMAGES",
      "regulatoryCode": "GN_2R3R_DR",
      "limits": [
        {
          "basis": "PER_CLAIM",
          "type": "FIXED",
          "amount": {
            "amount": "500000",
            "currency": "GNF"
          }
        }
      ],
      "deductibles": []
    },
    {
      "code": "INDIVIDUELLE_CONDUCTEUR",
      "name": {
        "fr": "Individuelle conducteur",
        "en": "Rider personal accident"
      },
      "nature": "DRIVER_PERSONAL_ACCIDENT",
      "mandatoryByLaw": false,
      "taxCategory": "AUTO_DOMMAGES",
      "regulatoryCode": "GN_2R3R_IC",
      "limits": [
        {
          "basis": "PER_CLAIM",
          "type": "FIXED",
          "amount": {
            "amount": "5000000",
            "currency": "GNF"
          }
        }
      ],
      "deductibles": []
    },
    {
      "code": "VOL",
      "name": {
        "fr": "Vol",
        "en": "Theft"
      },
      "nature": "THEFT",
      "mandatoryByLaw": false,
      "taxCategory": "AUTO_DOMMAGES",
      "regulatoryCode": "GN_2R3R_VOL",
      "limits": [
        {
          "basis": "PER_CLAIM",
          "type": "PERCENT_OF_SUM_INSURED",
          "percentage": "100"
        }
      ],
      "deductibles": [
        {
          "type": "PERCENT_OF_CLAIM",
          "percentage": "20",
          "minimum": {
            "amount": "100000",
            "currency": "GNF"
          }
        }
      ]
    }
  ],
  "plans": [
    {
      "code": "TIERS",
      "name": {
        "fr": "Tiers",
        "en": "Third party"
      },
      "coverages": [
        {
          "coverageCode": "RC",
          "inclusion": "INCLUDED"
        },
        {
          "coverageCode": "DEFENSE_RECOURS",
          "inclusion": "INCLUDED"
        }
      ]
    },
    {
      "code": "TIERS_PLUS",
      "name": {
        "fr": "Tiers Plus",
        "en": "Third party plus"
      },
      "coverages": [
        {
          "coverageCode": "RC",
          "inclusion": "INCLUDED"
        },
        {
          "coverageCode": "DEFENSE_RECOURS",
          "inclusion": "INCLUDED"
        },
        {
          "coverageCode": "INDIVIDUELLE_CONDUCTEUR",
          "inclusion": "INCLUDED"
        },
        {
          "coverageCode": "VOL",
          "inclusion": "OPTIONAL"
        }
      ]
    }
  ]
}
$json$::jsonb
from product.product p
where p.id = v.product_id and p.tenant_id = '0193f6d0-0000-7000-8000-000000000001'
  and p.code = 'DEUX-TROIS-ROUES-GN' and v.number = '0.1';

update product.product_version v
set definition = $json$
{
  "name": {
    "fr": "Multirisque Habitation Guinée",
    "en": "Home Insurance Guinea"
  },
  "description": {
    "fr": "Assurance du logement et de son contenu en Guinée : incendie, dégâts des eaux, vol, dommages électriques et responsabilité civile vie privée.",
    "en": "Insurance for the home and its contents in Guinea: fire, water damage, theft, electrical damage and personal liability."
  },
  "coverages": [
    {
      "code": "RC_VIE_PRIVEE",
      "name": {
        "fr": "Responsabilité civile vie privée",
        "en": "Personal liability"
      },
      "nature": "LIABILITY",
      "mandatoryByLaw": false,
      "taxCategory": "MRH",
      "regulatoryCode": "GN_MRH_RC",
      "limits": [
        {
          "basis": "PER_CLAIM",
          "type": "FIXED",
          "amount": {
            "amount": "50000000",
            "currency": "GNF"
          }
        }
      ],
      "deductibles": []
    },
    {
      "code": "INCENDIE",
      "name": {
        "fr": "Incendie et explosion",
        "en": "Fire and explosion"
      },
      "nature": "FIRE",
      "mandatoryByLaw": false,
      "taxCategory": "MRH",
      "regulatoryCode": "GN_MRH_INC",
      "limits": [
        {
          "basis": "PER_CLAIM",
          "type": "PERCENT_OF_SUM_INSURED",
          "percentage": "100"
        }
      ],
      "deductibles": [
        {
          "type": "FIXED",
          "amount": {
            "amount": "100000",
            "currency": "GNF"
          }
        }
      ]
    },
    {
      "code": "DEGATS_DES_EAUX",
      "name": {
        "fr": "Dégâts des eaux",
        "en": "Water damage"
      },
      "nature": "WATER_DAMAGE",
      "mandatoryByLaw": false,
      "taxCategory": "MRH",
      "regulatoryCode": "GN_MRH_DDE",
      "limits": [
        {
          "basis": "PER_CLAIM",
          "type": "FIXED",
          "amount": {
            "amount": "10000000",
            "currency": "GNF"
          }
        }
      ],
      "deductibles": [
        {
          "type": "FIXED",
          "amount": {
            "amount": "50000",
            "currency": "GNF"
          }
        }
      ]
    },
    {
      "code": "VOL",
      "name": {
        "fr": "Vol et vandalisme",
        "en": "Theft and vandalism"
      },
      "nature": "THEFT",
      "mandatoryByLaw": false,
      "taxCategory": "MRH",
      "regulatoryCode": "GN_MRH_VOL",
      "limits": [
        {
          "basis": "PER_CLAIM",
          "type": "PERCENT_OF_SUM_INSURED",
          "percentage": "50"
        }
      ],
      "deductibles": [
        {
          "type": "PERCENT_OF_CLAIM",
          "percentage": "10",
          "minimum": {
            "amount": "100000",
            "currency": "GNF"
          }
        }
      ]
    },
    {
      "code": "DOMMAGES_ELECTRIQUES",
      "name": {
        "fr": "Dommages électriques",
        "en": "Electrical damage"
      },
      "nature": "ELECTRICAL_DAMAGE",
      "mandatoryByLaw": false,
      "taxCategory": "MRH",
      "regulatoryCode": "GN_MRH_DE",
      "limits": [
        {
          "basis": "PER_CLAIM",
          "type": "FIXED",
          "amount": {
            "amount": "5000000",
            "currency": "GNF"
          }
        }
      ],
      "deductibles": [
        {
          "type": "FIXED",
          "amount": {
            "amount": "50000",
            "currency": "GNF"
          }
        }
      ]
    },
    {
      "code": "ASSISTANCE",
      "name": {
        "fr": "Assistance au domicile",
        "en": "Home assistance"
      },
      "nature": "ASSISTANCE",
      "mandatoryByLaw": false,
      "taxCategory": "MRH",
      "regulatoryCode": "GN_MRH_ASS",
      "limits": [
        {
          "basis": "PER_EVENT",
          "type": "FIXED",
          "amount": {
            "amount": "2000000",
            "currency": "GNF"
          }
        }
      ],
      "deductibles": []
    }
  ],
  "plans": [
    {
      "code": "ESSENTIELLE",
      "name": {
        "fr": "Essentielle",
        "en": "Essential"
      },
      "coverages": [
        {
          "coverageCode": "RC_VIE_PRIVEE",
          "inclusion": "INCLUDED"
        },
        {
          "coverageCode": "INCENDIE",
          "inclusion": "INCLUDED"
        },
        {
          "coverageCode": "DEGATS_DES_EAUX",
          "inclusion": "INCLUDED"
        },
        {
          "coverageCode": "ASSISTANCE",
          "inclusion": "OPTIONAL"
        }
      ]
    },
    {
      "code": "CONFORT",
      "name": {
        "fr": "Confort",
        "en": "Comfort"
      },
      "coverages": [
        {
          "coverageCode": "RC_VIE_PRIVEE",
          "inclusion": "INCLUDED"
        },
        {
          "coverageCode": "INCENDIE",
          "inclusion": "INCLUDED"
        },
        {
          "coverageCode": "DEGATS_DES_EAUX",
          "inclusion": "INCLUDED"
        },
        {
          "coverageCode": "VOL",
          "inclusion": "INCLUDED"
        },
        {
          "coverageCode": "DOMMAGES_ELECTRIQUES",
          "inclusion": "INCLUDED"
        },
        {
          "coverageCode": "ASSISTANCE",
          "inclusion": "INCLUDED"
        }
      ]
    }
  ]
}
$json$::jsonb
from product.product p
where p.id = v.product_id and p.tenant_id = '0193f6d0-0000-7000-8000-000000000001'
  and p.code = 'MRH-GN' and v.number = '0.1';
