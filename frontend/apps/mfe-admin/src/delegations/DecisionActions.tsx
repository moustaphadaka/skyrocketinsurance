import type { Delegation } from '@skyrocket/api-client';
import type { Locale } from '@skyrocket/i18n';
import { Button } from '@skyrocket/design-system';
import { useTranslation } from '@skyrocket/i18n/react';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { useState, type FormEvent } from 'react';
import { useApi } from '../api';
import { fieldErrors, ProblemAlert, problemOf, TextAreaField } from '../fields';
import { formatDay } from './format';

export type Decision = 'approved' | 'rejected';

const SHOWN = new Set(['/reason']);

/**
 * Décision sur une délégation en attente : approuver, ou rejeter avec un motif. Son auteur ne la décide pas
 * (séparation des tâches, vérifiée aussi par l'API) : il voit qu'elle attend un second administrateur.
 */
export function DecisionActions({
  delegation,
  me,
  locale,
  onDecided,
}: {
  delegation: Delegation;
  /** Utilisateur connecté ; tant qu'il n'est pas connu, aucune action n'est proposée. */
  me: string | undefined;
  locale: Locale;
  onDecided: (decision: Decision) => void;
}) {
  const { t } = useTranslation();
  const api = useApi();
  const queryClient = useQueryClient();
  const [rejecting, setRejecting] = useState(false);
  const [reason, setReason] = useState('');
  const [missing, setMissing] = useState(false);
  const decide = useMutation({
    mutationFn: (decision: Decision) =>
      decision === 'approved' ? api.approveDelegation(delegation.id) : api.rejectDelegation(delegation.id, reason.trim()),
    onSuccess: async (_, decision) => {
      await Promise.all([
        queryClient.invalidateQueries({ queryKey: ['delegations'] }),
        queryClient.invalidateQueries({ queryKey: ['agreement'] }),
      ]);
      onDecided(decision);
    },
  });
  const problem = problemOf(decide.error);
  const errors = fieldErrors(problem);
  const date = formatDay(delegation.validFrom, locale);

  if (me === undefined) {
    return null;
  }
  if (delegation.proposedBy === me) {
    return <span className="admin-hint">{t('admin.delegations.awaitingOther')}</span>;
  }
  if (rejecting) {
    const title = t('admin.delegations.rejectOf', { date });
    const submit = (event: FormEvent) => {
      event.preventDefault();
      if (!reason.trim()) {
        setMissing(true);
        return;
      }
      setMissing(false);
      decide.mutate('rejected');
    };
    return (
      <form aria-label={title} className="admin-inline-form" onSubmit={submit}>
        <ProblemAlert problem={problem} shown={SHOWN} title={t('admin.form.failed')} />
        <TextAreaField
          label={t('admin.delegations.reason')}
          value={reason}
          onChange={setReason}
          maxLength={500}
          error={missing ? t('admin.delegations.reasonRequired') : errors.get('/reason')}
        />
        <div className="admin-actions">
          <Button type="submit" disabled={decide.isPending}>
            {t('admin.delegations.confirmReject')}
          </Button>
          <Button variant="ghost" onClick={() => setRejecting(false)}>
            {t('admin.form.cancel')}
          </Button>
        </div>
      </form>
    );
  }
  return (
    <div className="admin-actions">
      <ProblemAlert problem={problem} shown={SHOWN} title={t('admin.delegations.decisionFailed')} />
      <Button
        aria-label={t('admin.delegations.approveOf', { date })}
        disabled={decide.isPending}
        onClick={() => decide.mutate('approved')}
      >
        {t('admin.delegations.approve')}
      </Button>
      <Button variant="secondary" aria-label={t('admin.delegations.rejectOf', { date })} onClick={() => setRejecting(true)}>
        {t('admin.delegations.reject')}
      </Button>
    </div>
  );
}
