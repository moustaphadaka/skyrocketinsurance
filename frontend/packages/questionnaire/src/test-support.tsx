import { commonResources, createI18n } from '@skyrocket/i18n';
import { I18nProvider } from '@skyrocket/i18n/react';
import type { ReactNode } from 'react';
import type { QuestionModel, QuestionnaireModel } from './model';
import { questionnaireResources } from './resources';

export function Providers({ children, locale = 'fr' }: { children: ReactNode; locale?: 'fr' | 'en' }) {
  const i18n = createI18n(locale, {
    fr: { ...commonResources.fr, ...questionnaireResources.fr },
    en: { ...commonResources.en, ...questionnaireResources.en },
  });
  return <I18nProvider i18n={i18n}>{children}</I18nProvider>;
}

function question(code: string, step: string, type: QuestionModel['type'], label: string,
  more: Partial<QuestionModel> = {}): QuestionModel {
  return { code, step, type, label, required: true, contractual: true, options: [], showIf: [], ...more };
}

/** Questionnaire d'essai : usage, puissance (1 à 50), énergie, valeur vénale, antivol et sa marque si oui, date d'achat au-delà de 50 000 000. */
export function sampleModel(): QuestionnaireModel {
  return {
    steps: [
      { code: 'BESOIN', title: 'Votre besoin', purpose: 'NEED' },
      { code: 'VEHICULE', title: 'Le véhicule', purpose: 'RISK' },
      { code: 'CONDITIONS', title: 'Conditions de vente', purpose: 'SALE' },
    ],
    questions: [
      question('antivol', 'VEHICULE', 'BOOLEAN', 'Antivol agréé', { help: "Dispositif homologué par l'assureur." }),
      question('usage', 'BESOIN', 'LIST', 'Usage du véhicule', {
        contractual: false,
        options: [
          { value: 'PRIVE', label: 'Usage privé' },
          { value: 'PROFESSIONNEL', label: 'Déplacements professionnels' },
        ],
      }),
      question('puissanceFiscale', 'VEHICULE', 'NUMBER', 'Puissance fiscale', {
        variable: 'puissanceFiscale', minimum: '1', maximum: '50',
      }),
      question('valeurVenale', 'VEHICULE', 'AMOUNT', 'Valeur vénale', { minimum: '0' }),
      question('antivolMarque', 'VEHICULE', 'TEXT', "Marque de l'antivol", {
        maxLength: 10, showIf: [{ question: 'antivol', values: [true] }],
      }),
      question('dateAchat', 'VEHICULE', 'DATE', "Date d'achat", {
        required: false, showIf: [{ question: 'valeurVenale', minimum: '50000000' }],
      }),
      question('modele', 'VEHICULE', 'TEXT', 'Modèle', {
        required: false, showIf: [{ question: 'antivolMarque', values: ['X'] }],
      }),
    ],
  };
}
