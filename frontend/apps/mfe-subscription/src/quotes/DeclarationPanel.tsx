import type { QuoteDeclaration, QuoteDeclaredAnswer } from '@skyrocket/api-client';
import type { Locale } from '@skyrocket/i18n';
import { useTranslation } from '@skyrocket/i18n/react';
import { useId } from 'react';
import { day } from '../format';
import { Section } from '../sections';

const PURPOSES = ['NEED', 'RISK', 'SALE'] as const;

/** Réponse déclarée telle qu'on la lit : oui ou non, libellé d'option, nombre groupé, date, texte. */
function answerText(answer: QuoteDeclaredAnswer, locale: Locale, yes: string, no: string): string {
  if (answer.answerLabel) {
    return answer.answerLabel;
  }
  const value = answer.answer;
  if (typeof value === 'boolean') {
    return value ? yes : no;
  }
  if (typeof value === 'number') {
    return new Intl.NumberFormat(locale).format(value);
  }
  if (typeof value === 'string' && /^\d{4}-\d{2}-\d{2}$/.test(value)) {
    return day(value, locale);
  }
  return String(value ?? '');
}

function PurposeGroup({ purpose, answers }: { purpose: (typeof PURPOSES)[number]; answers: QuoteDeclaredAnswer[] }) {
  const { t, locale } = useTranslation();
  const id = useId();
  return (
    <div role="group" aria-labelledby={id} className="subscription-declaration-group">
      <h3 id={id}>{t(`questionnaire.purpose.${purpose}`)}</h3>
      <dl className="subscription-facts">
        {answers.map((answer) => (
          <div key={answer.code}>
            <dt>{answer.label}</dt>
            <dd>
              {answerText(answer, locale, t('questionnaire.yes'), t('questionnaire.no'))}
              {answer.contractual ? (
                <span className="subscription-hint"> · {t('subscription.quote.declaration.contractual')}</span>
              ) : null}
            </dd>
          </div>
        ))}
      </dl>
    </div>
  );
}

/**
 * Déclaration archivée à l'émission : un groupe par nature (besoin, risque, conditions de vente), chaque question
 * avec son libellé exact et sa réponse, et la portée contractuelle des réponses qui engagent le client.
 */
export function DeclarationPanel({ declaration }: { declaration: QuoteDeclaration }) {
  const { t, locale } = useTranslation();
  return (
    <Section title={t('subscription.quote.declaration.title')}>
      <p className="subscription-hint">
        {t('subscription.quote.declaration.declaredOn', { date: day(declaration.declaredAt.slice(0, 10), locale) })}
      </p>
      {PURPOSES.map((purpose) => {
        const answers = declaration.answers.filter((answer) => answer.purpose === purpose);
        return answers.length > 0 ? <PurposeGroup key={purpose} purpose={purpose} answers={answers} /> : null;
      })}
    </Section>
  );
}
