import { useTranslation } from '@skyrocket/i18n/react';
import { useQueryClient } from '@tanstack/react-query';
import { useId } from 'react';

/** Longueur maximale de la note d'un avenant (contrat policy.yaml). */
export const MAX_NOTE = 500;

/** Clé de requête de l'historique d'un contrat, partagée par l'historique et la ligne d'état. */
export const transactionsKey = (policyId: string) => ['policy-transactions', policyId];

/** Relit le contrat, son historique et son attestation après un acte de gestion. */
export function useRefreshPolicy(policyId: string): () => Promise<unknown> {
  const queryClient = useQueryClient();
  return () =>
    Promise.all([
      queryClient.invalidateQueries({ queryKey: ['policy', policyId] }),
      queryClient.invalidateQueries({ queryKey: transactionsKey(policyId) }),
      queryClient.invalidateQueries({ queryKey: ['attestation', policyId] }),
    ]);
}

/** Note facultative d'un acte, sans espaces autour ; absente si vide. */
export function noteOf(note: string): { note?: string } {
  return note.trim() === '' ? {} : { note: note.trim() };
}

/** Liste de choix obligatoire (motif, document) : message sous le champ quand il manque, aide facultative. */
export function ChoiceField({
  label,
  value,
  choices,
  missing,
  help,
  onChange,
}: {
  label: string;
  value: string;
  choices: readonly (readonly [code: string, label: string])[];
  /** Message affiché quand le choix manque, ou null. */
  missing: string | null;
  help?: string;
  onChange: (value: string) => void;
}) {
  const { t } = useTranslation();
  const id = useId();
  return (
    <div className="subscription-field">
      <label>
        {label}
        <select
          value={value}
          onChange={(event) => onChange(event.target.value)}
          aria-invalid={missing !== null}
          aria-describedby={missing !== null ? id : undefined}
        >
          <option value="">{t('subscription.policy.manage.choose')}</option>
          {choices.map(([code, text]) => (
            <option key={code} value={code}>
              {text}
            </option>
          ))}
        </select>
      </label>
      {missing !== null ? (
        <p id={id} className="subscription-field-error">
          {missing}
        </p>
      ) : null}
      {help ? <p className="subscription-hint">{help}</p> : null}
    </div>
  );
}

/** Note facultative d'un acte de gestion, reprise dans l'avenant. */
export function NoteField({ value, onChange }: { value: string; onChange: (value: string) => void }) {
  const { t } = useTranslation();
  return (
    <div className="subscription-field">
      <label>
        {t('subscription.policy.manage.note')}
        <textarea rows={2} maxLength={MAX_NOTE} value={value} onChange={(event) => onChange(event.target.value)} />
      </label>
    </div>
  );
}
