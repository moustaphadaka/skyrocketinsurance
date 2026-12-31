import type { Delegation } from '@skyrocket/api-client';
import type { Locale } from '@skyrocket/i18n';
import { Button, OnBehalfDialog, type OnBehalf } from '@skyrocket/design-system';
import { useTranslation } from '@skyrocket/i18n/react';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { useState, type FormEvent } from 'react';
import { useApi } from '../api';
import { fieldErrors, ProblemAlert, problemOf, TextAreaField } from '../fields';
import { formatDay } from './format';

export type Decision = 'approved' | 'rejected';

const SHOWN = new Set(['/reason']);

/** Page où l'administrateur définit son code de validation, sous le montage du shell. */
const CODE_PAGE = '/administration/code-de-validation';

/** Liens annoncés par l'API : approve et reject, ou approveOnBehalf et rejectOnBehalf pour le proposant. */
function linksOf(delegation: Delegation): Record<string, { href: string } | undefined> {
  return delegation._links as Record<string, { href: string } | undefined>;
}

/**
 * Décision sur une délégation en attente : approuver, ou rejeter avec un motif. Son auteur ne la décide pas
 * (séparation des tâches, vérifiée aussi par l'API) : il voit qu'elle attend un second administrateur, et, si l'API
 * le lui annonce, il peut décider au nom d'un autre administrateur avec un motif et son code (ADR-0049).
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
  onDecided: (decision: Decision, onBehalf: boolean) => void;
}) {
  const { t } = useTranslation();
  const api = useApi();
  const queryClient = useQueryClient();
  const [rejecting, setRejecting] = useState<'normal' | 'onBehalf' | null>(null);
  const [reason, setReason] = useState('');
  const [missing, setMissing] = useState(false);
  const [dialog, setDialog] = useState<Decision | null>(null);
  const settle = async (decision: Decision, onBehalf: boolean) => {
    await Promise.all([
      queryClient.invalidateQueries({ queryKey: ['delegations'] }),
      queryClient.invalidateQueries({ queryKey: ['agreement'] }),
    ]);
    onDecided(decision, onBehalf);
  };
  const decide = useMutation({
    mutationFn: (decision: Decision) =>
      decision === 'approved' ? api.approveDelegation(delegation.id) : api.rejectDelegation(delegation.id, reason.trim()),
    onSuccess: (_, decision) => settle(decision, false),
  });
  const problem = problemOf(decide.error);
  const errors = fieldErrors(problem);
  const date = formatDay(delegation.validFrom, locale);
  const links = linksOf(delegation);

  const confirmOnBehalf = async (onBehalf: OnBehalf) => {
    const decision = dialog ?? 'approved';
    await (decision === 'approved'
      ? api.approveDelegation(delegation.id, undefined, onBehalf)
      : api.rejectDelegation(delegation.id, reason.trim(), onBehalf));
    setDialog(null);
    await settle(decision, true);
  };
  const onBehalfStep =
    dialog === null ? null : (
      <OnBehalfDialog
        title={t(dialog === 'approved' ? 'admin.delegations.approveOnBehalfTitle' : 'admin.delegations.rejectOnBehalfTitle')}
        actingFor={t('admin.delegations.anotherAdmin')}
        onConfirm={confirmOnBehalf}
        onClose={() => setDialog(null)}
        codePageHref={CODE_PAGE}
      />
    );

  if (me === undefined) {
    return null;
  }
  if (rejecting) {
    const onBehalf = rejecting === 'onBehalf';
    const title = t(onBehalf ? 'admin.delegations.rejectOnBehalfOf' : 'admin.delegations.rejectOf', { date });
    const submit = (event: FormEvent) => {
      event.preventDefault();
      if (!reason.trim()) {
        setMissing(true);
        return;
      }
      setMissing(false);
      if (onBehalf) {
        setDialog('rejected');
        return;
      }
      decide.mutate('rejected');
    };
    return (
      <>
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
              {t(onBehalf ? 'admin.delegations.confirmRejectOnBehalf' : 'admin.delegations.confirmReject')}
            </Button>
            <Button variant="ghost" onClick={() => setRejecting(null)}>
              {t('admin.form.cancel')}
            </Button>
          </div>
        </form>
        {onBehalfStep}
      </>
    );
  }
  if (delegation.proposedBy === me) {
    return (
      <div className="admin-actions">
        <span className="admin-hint">{t('admin.delegations.awaitingOther')}</span>
        {links.approveOnBehalf ? (
          <Button
            variant="secondary"
            aria-label={t('admin.delegations.approveOnBehalfOf', { date })}
            onClick={() => setDialog('approved')}
          >
            {t('admin.delegations.approveOnBehalf')}
          </Button>
        ) : null}
        {links.rejectOnBehalf ? (
          <Button
            variant="secondary"
            aria-label={t('admin.delegations.rejectOnBehalfOf', { date })}
            onClick={() => setRejecting('onBehalf')}
          >
            {t('admin.delegations.rejectOnBehalf')}
          </Button>
        ) : null}
        {onBehalfStep}
      </div>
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
      <Button variant="secondary" aria-label={t('admin.delegations.rejectOf', { date })} onClick={() => setRejecting('normal')}>
        {t('admin.delegations.reject')}
      </Button>
    </div>
  );
}
