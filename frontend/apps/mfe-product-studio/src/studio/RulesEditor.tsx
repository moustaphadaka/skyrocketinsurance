import type { PricingRule } from '@skyrocket/api-client';
import { Button } from '@skyrocket/design-system';
import { useTranslation } from '@skyrocket/i18n/react';
import type { Dispatch } from 'react';
import { bilingual } from './definition-state';
import { SelectField, TextField } from './fields';
import { emptyRule, type PricingAction } from './pricing-state';

const RULE_FIELDS = ['code', 'effect', 'condition', 'message', 'message/fr', 'message/en', 'level'];
const EFFECTS = ['REFERRAL', 'EXCLUSION', 'WARNING'] as const;
const LEVELS = ['1', '2', '3'] as const;

/** Pointeurs affichés par l'éditeur de la règle `index` (les autres vont dans l'alerte). */
export function rulePointers(index: number): string[] {
  const at = `/pricing/rules/${index}`;
  return [at, ...RULE_FIELDS.map((field) => `${at}/${field}`)];
}

interface RuleEditorProps {
  rule: PricingRule;
  index: number;
  errors: Map<string, string>;
  dispatch: Dispatch<PricingAction>;
}

/** Règle : code, effet, condition CEL, message bilingue et, pour un renvoi, le niveau de délégation demandé. */
function RuleEditor({ rule, index, errors, dispatch }: RuleEditorProps) {
  const { t } = useTranslation();
  const at = (path: string) => errors.get(`/pricing/rules/${index}/${path}`);
  const update = (changes: Partial<PricingRule>) => dispatch({ type: 'updateRule', index, changes });
  const general = errors.get(`/pricing/rules/${index}`);
  return (
    <fieldset className="studio-fieldset">
      <legend>{t('studio.pricingEditor.rule', { n: index + 1 })}</legend>
      {general ? <p className="studio-field-error">{general}</p> : null}
      <div className="studio-grid">
        <TextField label={t('studio.editor.code')} value={rule.code} error={at('code')} onChange={(code) => update({ code })} />
        <SelectField
          label={t('studio.pricingEditor.ruleEffect')}
          value={rule.effect}
          error={at('effect')}
          options={EFFECTS.map((effect) => ({ value: effect, label: t(`studio.pricing.rules.effects.${effect}`) }))}
          onChange={(effect) => update({ effect })}
        />
        {rule.effect === 'REFERRAL' ? (
          <SelectField
            label={t('studio.pricingEditor.ruleLevel')}
            value={String(rule.level ?? 1)}
            error={at('level')}
            options={LEVELS.map((level) => ({ value: level, label: level }))}
            onChange={(level) => update({ level: Number(level) })}
          />
        ) : null}
        <TextField
          label={t('studio.pricingEditor.ruleCondition')}
          value={rule.condition}
          error={at('condition')}
          maxLength={1000}
          onChange={(condition) => update({ condition })}
        />
        <TextField
          label={t('studio.pricingEditor.ruleMessageFr')}
          value={rule.message.fr}
          error={at('message/fr') ?? at('message')}
          maxLength={500}
          onChange={(fr) => update({ message: bilingual(fr, rule.message.en) })}
        />
        <TextField
          label={t('studio.pricingEditor.ruleMessageEn')}
          value={rule.message.en ?? ''}
          error={at('message/en')}
          maxLength={500}
          onChange={(en) => update({ message: bilingual(rule.message.fr, en) })}
        />
      </div>
      <Button variant="ghost" onClick={() => dispatch({ type: 'removeRule', index })}>
        {t('studio.pricingEditor.removeRule', { n: index + 1 })}
      </Button>
    </fieldset>
  );
}

interface RulesEditorProps {
  rules: readonly PricingRule[];
  errors: Map<string, string>;
  dispatch: Dispatch<PricingAction>;
}

/** Règles de souscription du modèle tarifaire (§4.2) : chaque règle, puis « Ajouter une règle ». */
export function RulesEditor({ rules, errors, dispatch }: RulesEditorProps) {
  const { t } = useTranslation();
  return (
    <>
      <h3>{t('studio.pricingEditor.rules')}</h3>
      <p>{t('studio.pricingEditor.rulesHint')}</p>
      {rules.map((rule, index) => (
        <RuleEditor key={index} rule={rule} index={index} errors={errors} dispatch={dispatch} />
      ))}
      <Button variant="secondary" onClick={() => dispatch({ type: 'addRule', rule: emptyRule() })}>
        {t('studio.pricingEditor.addRule')}
      </Button>
    </>
  );
}
