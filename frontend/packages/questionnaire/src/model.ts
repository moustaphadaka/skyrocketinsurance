/**
 * Questionnaire tel que l'écran le montre, libellés déjà dans la langue de l'utilisateur. L'offre de vente de
 * l'api-client et l'aperçu de l'atelier (définition traduite) ont cette forme.
 */
export interface QuestionnaireModel {
  steps: StepModel[];
  questions: QuestionModel[];
}

/** Étape : besoin (devoir de conseil), déclaration du risque, conditions de vente. */
export interface StepModel {
  code: string;
  title: string;
  purpose: 'NEED' | 'RISK' | 'SALE';
}

export type QuestionType = 'TEXT' | 'NUMBER' | 'AMOUNT' | 'DATE' | 'LIST' | 'BOOLEAN';

export interface QuestionModel {
  code: string;
  step: string;
  type: QuestionType;
  label: string;
  help?: string;
  required: boolean;
  contractual: boolean;
  /** Variable tarifaire que la réponse renseigne. */
  variable?: string;
  options?: OptionModel[];
  /** Bornes d'une réponse numérique, en chaînes décimales. */
  minimum?: string;
  maximum?: string;
  /** Longueur maximale d'une réponse texte (200 sans elle). */
  maxLength?: number;
  /** Conditions d'affichage, toutes requises. */
  showIf?: ConditionModel[];
}

export interface OptionModel {
  value: string;
  label: string;
}

/** La question visée, posée avant, a l'une des valeurs, ou une réponse numérique entre les bornes incluses. */
export interface ConditionModel {
  question: string;
  values?: (string | boolean)[];
  minimum?: string;
  maximum?: string;
}

/** Réponse telle que l'écran la tient : texte tapé (nombres compris), option, oui ou non ; '' sans réponse. */
export type AnswerValue = string | boolean;

/** Erreur d'une réponse : clé sous « questionnaire.errors » et ses paramètres. */
export interface AnswerError {
  key: 'number' | 'date' | 'between' | 'atLeast' | 'atMost' | 'tooLong';
  params: Record<string, string | number>;
}
