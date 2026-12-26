import {
  ApiProblemError,
  type CheckPreview,
  type DocumentCorrections,
  type DocumentPiece,
  type DocumentPieceDecision,
  type DocumentPieceWithEtag,
  type DocumentReviewPage,
  type PieceAuditOutcome,
} from '@skyrocket/api-client';
import { Button, PageHeader, StatusBadge, type StatusTone } from '@skyrocket/design-system';
import type { Locale } from '@skyrocket/i18n';
import { useTranslation } from '@skyrocket/i18n/react';
import { useMutation, useQuery, useQueryClient, type InfiniteData } from '@tanstack/react-query';
import { useState, type FormEvent } from 'react';
import { Link, useLocation, useParams } from 'react-router';
import { useApi } from './api';
import { dateTime, fieldErrors, messageOf, problemOf } from './format';
import { PieceImage } from './PieceImage';

type Check = DocumentPiece['checks'][number];

const OUTCOME_TONES: Record<Check['outcome'], StatusTone> = { PASSED: 'success', FAILED: 'danger', UNCERTAIN: 'warning' };
const STATUS_TONES: Record<DocumentPiece['status'], StatusTone> = {
  PENDING: 'info',
  TO_REVIEW: 'warning',
  VALIDATED: 'success',
  REJECTED: 'danger',
  SUPERSEDED: 'neutral',
};

/** Seuil sous lequel la confiance d'un champ est signalée. */
const LOW_CONFIDENCE = 0.8;

function isConflict(error: unknown): boolean {
  return error instanceof ApiProblemError && error.problem.status === 412;
}

function Checks({ checks }: { checks: readonly Check[] }) {
  const { t } = useTranslation();
  return (
    <ul className="review-checks">
      {checks.map((check) => (
        <li key={check.code}>
          <span>{t(`review.checks.${check.code}`, { defaultValue: check.code })}</span>{' '}
          <StatusBadge tone={OUTCOME_TONES[check.outcome]}>{t(`review.outcomes.${check.outcome}`)}</StatusBadge>
          {check.message ? <p className="review-hint">{check.message}</p> : null}
        </li>
      ))}
    </ul>
  );
}

/** Alerte d'un échec d'enregistrement : décision concurrente (412, rechargement proposé) ou autre erreur. */
function Failure({ error, failedKey, onReload }: { error: unknown; failedKey: string; onReload: () => void }) {
  const { t } = useTranslation();
  if (isConflict(error)) {
    return (
      <div role="alert" className="review-error">
        <p>{t('review.conflict')}</p>
        <Button variant="secondary" onClick={onReload}>
          {t('review.reload')}
        </Button>
      </div>
    );
  }
  return (
    <p role="alert" className="review-error">
      {t(failedKey, { message: messageOf(error) })}
    </p>
  );
}

/** Choix exclusif (valider ou refuser, confirmer ou infirmer) et motif obligatoire, validés avant l'envoi. */
function ReasonedChoice<T extends string>({
  name,
  options,
  reasonLabel,
  submitLabel,
  chooseMessage,
  reasonMessage,
  pending,
  serverReasonError,
  onSubmit,
}: {
  name: string;
  options: readonly { value: T; label: string }[];
  reasonLabel: string;
  submitLabel: string;
  chooseMessage: string;
  reasonMessage: string;
  pending: boolean;
  serverReasonError: string | undefined;
  onSubmit: (choice: T, reason: string) => void;
}) {
  const [choice, setChoice] = useState<T | null>(null);
  const [reason, setReason] = useState('');
  const [errors, setErrors] = useState<{ choice?: string; reason?: string }>({});
  const reasonError = errors.reason ?? serverReasonError;

  const submit = (event: FormEvent) => {
    event.preventDefault();
    const next: { choice?: string; reason?: string } = {};
    if (!choice) {
      next.choice = chooseMessage;
    }
    if (reason.trim() === '') {
      next.reason = reasonMessage;
    }
    setErrors(next);
    if (choice && !next.reason) {
      onSubmit(choice, reason.trim());
    }
  };

  return (
    <form className="review-form" noValidate onSubmit={submit}>
      <div className="review-choices" role="radiogroup" aria-describedby={errors.choice ? `${name}-choice-error` : undefined}>
        {options.map((option) => (
          <label key={option.value}>
            <input
              type="radio"
              name={name}
              value={option.value}
              checked={choice === option.value}
              onChange={() => setChoice(option.value)}
            />{' '}
            {option.label}
          </label>
        ))}
      </div>
      {errors.choice ? (
        <p id={`${name}-choice-error`} className="review-field-error">
          {errors.choice}
        </p>
      ) : null}
      <div className="review-field">
        <label htmlFor={`${name}-reason`}>{reasonLabel}</label>
        <textarea
          id={`${name}-reason`}
          rows={3}
          maxLength={500}
          value={reason}
          aria-invalid={reasonError ? 'true' : 'false'}
          aria-describedby={reasonError ? `${name}-reason-error` : undefined}
          onChange={(event) => setReason(event.target.value)}
        />
      </div>
      {reasonError ? (
        <p id={`${name}-reason-error`} className="review-field-error">
          {reasonError}
        </p>
      ) : null}
      <div>
        <Button type="submit" disabled={pending}>
          {submitLabel}
        </Button>
      </div>
    </form>
  );
}

/**
 * Revue d'une pièce (§7.7, §7.8) : image normalisée avec les zones des champs, champs lus corrigeables avec leur
 * confiance, contrôles de l'IA et contrôles rejoués sur les corrections ; décision motivée de l'agent (avec ses
 * corrections) sur une pièce à vérifier ou refusée, ou audit motivé d'une validation automatique tirée.
 */
export function ReviewPage({ locale }: { locale: Locale }) {
  const { t } = useTranslation();
  const api = useApi();
  const queryClient = useQueryClient();
  const { quoteId = '', pieceId = '' } = useParams();
  const fromAudit = (useLocation().state as { queue?: string } | null)?.queue === 'audit';
  const key = ['piece', quoteId, pieceId];
  const query = useQuery({ queryKey: key, queryFn: () => api.getQuoteDocument(quoteId, pieceId) });
  const [values, setValues] = useState<Record<string, string>>({});
  const [hovered, setHovered] = useState<string | null>(null);
  const [focused, setFocused] = useState<string | null>(null);
  const [notice, setNotice] = useState<string | null>(null);

  const saved = (result: DocumentPieceWithEtag, message: string) => {
    queryClient.setQueryData(key, result);
    // La pièce traitée quitte les files tout de suite (le retour à la file ne la montre pas le temps du rechargement),
    // puis les files se rechargent.
    queryClient.setQueriesData<InfiniteData<DocumentReviewPage>>({ queryKey: ['document-reviews'] }, (data) =>
      data
        ? { ...data, pages: data.pages.map((page) => ({ ...page, items: page.items.filter((item) => item.pieceId !== pieceId) })) }
        : data,
    );
    void queryClient.invalidateQueries({ queryKey: ['document-reviews'], refetchType: 'all' });
    setNotice(message);
  };
  const preview = useMutation({
    mutationFn: (corrections: DocumentCorrections) => api.checkQuoteDocument(quoteId, pieceId, corrections),
  });
  const decide = useMutation({
    mutationFn: ({ etag, decision, reason, corrections }: { etag: string; decision: DocumentPieceDecision; reason: string; corrections: DocumentCorrections | undefined }) =>
      api.decideQuoteDocument(quoteId, pieceId, etag, decision, reason, corrections),
    onSuccess: (result) => saved(result, t('review.decision.done')),
  });
  const audit = useMutation({
    mutationFn: ({ etag, outcome, reason }: { etag: string; outcome: PieceAuditOutcome; reason: string }) =>
      api.auditQuoteDocument(quoteId, pieceId, etag, outcome, reason),
    onSuccess: (result) => saved(result, t('review.audit.done')),
  });
  const reload = () => {
    decide.reset();
    audit.reset();
    void query.refetch();
  };

  const back = (
    <Link to={fromAudit ? '/?file=audit' : '/'} className="review-back">
      ← {t('review.back')}
    </Link>
  );
  if (query.isPending) {
    return <p role="status">{t('review.loading')}</p>;
  }
  if (query.isError) {
    return (
      <section>
        {back}
        <p role="alert" className="review-error">
          {t('review.loadFailed')}
        </p>
      </section>
    );
  }

  const { piece, etag } = query.data;
  const corrections: DocumentCorrections = {};
  for (const field of piece.fields) {
    const edited = values[field.name];
    if (edited !== undefined && edited !== (field.value ?? '')) {
      corrections[field.name] = edited;
    }
  }
  const corrected = Object.keys(corrections).length > 0;
  const decideErrors = fieldErrors(problemOf(decide.error));
  const checkErrors = fieldErrors(problemOf(preview.error));
  const auditErrors = fieldErrors(problemOf(audit.error));
  const active = hovered ?? focused;
  const result: CheckPreview | undefined = preview.data;

  return (
    <section className="review-page">
      {back}
      <PageHeader
        title={piece.label}
        subtitle={`${t(`review.statuses.${piece.status}`)} · ${dateTime(piece.uploadedAt, locale)}`}
      />
      {notice ? (
        <p role="status" className="review-success">
          {notice}
        </p>
      ) : null}
      <div className="review-layout">
        <PieceImage quoteId={quoteId} pieceId={pieceId} label={piece.label} fields={piece.fields} active={active} />
        <div className="review-side">
          <p>
            <StatusBadge tone={STATUS_TONES[piece.status]}>{t(`review.statuses.${piece.status}`)}</StatusBadge>
          </p>
          {piece.instruction ? (
            <p className="review-instruction">
              <strong>{t('review.instruction')} : </strong>
              {piece.instruction}
            </p>
          ) : null}
          {piece.audit && piece.audit.status !== 'SAMPLED' ? (
            <div className="review-audit-result">
              <p>{t(`review.audit.${piece.audit.status}`, { by: piece.audit.auditedBy, reason: piece.audit.reason })}</p>
              {piece.audit.afterIssue ? <p className="review-hint">{t('review.audit.afterIssue')}</p> : null}
            </div>
          ) : null}

          <h2>{t('review.fieldsTitle')}</h2>
          {piece.fields.length === 0 ? (
            <p>{t('review.noFields')}</p>
          ) : (
            <>
              <p className="review-hint">{t('review.fieldsHint')}</p>
              <div className="review-fields">
                {piece.fields.map((field) => {
                  const error = decideErrors.get(`/corrections/${field.name}`) ?? checkErrors.get(`/corrections/${field.name}`);
                  const value = values[field.name] ?? field.value ?? '';
                  return (
                    <div key={field.name} className="review-field" data-low={field.confidence < LOW_CONFIDENCE ? 'true' : undefined}>
                      <label htmlFor={`review-field-${field.name}`}>{t(`review.fields.${field.name}`, { defaultValue: field.name })}</label>
                      <input
                        id={`review-field-${field.name}`}
                        value={value}
                        maxLength={200}
                        aria-invalid={error ? 'true' : 'false'}
                        aria-describedby={`review-field-${field.name}-hint`}
                        onChange={(event) => setValues((current) => ({ ...current, [field.name]: event.target.value }))}
                        onMouseEnter={() => setHovered(field.name)}
                        onMouseLeave={() => setHovered(null)}
                        onFocus={() => setFocused(field.name)}
                        onBlur={() => setFocused(null)}
                      />
                      <span id={`review-field-${field.name}-hint`} className="review-hint">
                        {t('review.confidence', { value: Math.round(field.confidence * 100) })}
                        {corrections[field.name] !== undefined ? <strong className="review-corrected"> · {t('review.corrected')}</strong> : null}
                      </span>
                      {error ? <span className="review-field-error">{error}</span> : null}
                    </div>
                  );
                })}
              </div>
              {piece._links.decide ? (
                <Button variant="secondary" disabled={!corrected || preview.isPending} onClick={() => preview.mutate(corrections)}>
                  {preview.isPending ? t('review.verifying') : t('review.verify')}
                </Button>
              ) : null}
            </>
          )}
          {preview.isError && checkErrors.size === 0 ? (
            <p role="alert" className="review-error">
              {t('review.previewFailed', { message: messageOf(preview.error) })}
            </p>
          ) : null}
          {result ? (
            <section className="review-preview" aria-labelledby="review-preview-title">
              <h3 id="review-preview-title">{t('review.previewTitle')}</h3>
              <p>{t('review.previewStatus', { status: t(`review.statuses.${result.status}`) })}</p>
              {result.instruction ? <p className="review-hint">{result.instruction}</p> : null}
              <Checks checks={result.checks} />
            </section>
          ) : null}

          {piece.corrections && piece.corrections.length > 0 ? (
            <>
              <h2>{t('review.recordedCorrections')}</h2>
              <ul>
                {piece.corrections.map((correction) => (
                  <li key={correction.field}>
                    {t('review.correctionLine', {
                      field: t(`review.fields.${correction.field}`, { defaultValue: correction.field }),
                      before: correction.before ?? t('review.blank'),
                      after: correction.after ?? t('review.blank'),
                    })}
                  </li>
                ))}
              </ul>
            </>
          ) : null}

          <h2>{t('review.checksTitle')}</h2>
          <Checks checks={piece.checks} />

          {piece._links.decide ? (
            <section aria-labelledby="review-decision-title">
              <h2 id="review-decision-title">{t('review.decision.title')}</h2>
              <ReasonedChoice<DocumentPieceDecision>
                name="decision"
                options={[
                  { value: 'VALIDATED', label: t('review.decision.validate') },
                  { value: 'REJECTED', label: t('review.decision.reject') },
                ]}
                reasonLabel={t('review.decision.reason')}
                submitLabel={decide.isPending ? t('review.decision.saving') : t('review.decision.submit')}
                chooseMessage={t('review.decision.choose')}
                reasonMessage={t('review.decision.reasonRequired')}
                pending={decide.isPending}
                serverReasonError={decideErrors.get('/reason')}
                onSubmit={(decision, reason) => {
                  setNotice(null);
                  decide.mutate({ etag, decision, reason, corrections: corrected ? corrections : undefined });
                }}
              />
              {decide.isError && decideErrors.size === 0 ? (
                <Failure error={decide.error} failedKey="review.decision.failed" onReload={reload} />
              ) : null}
            </section>
          ) : null}

          {piece._links.audit ? (
            <section aria-labelledby="review-audit-title">
              <h2 id="review-audit-title">{t('review.audit.title')}</h2>
              <p className="review-hint">{t('review.audit.hint')}</p>
              <ReasonedChoice<PieceAuditOutcome>
                name="audit"
                options={[
                  { value: 'CONFIRMED', label: t('review.audit.confirm') },
                  { value: 'OVERTURNED', label: t('review.audit.overturn') },
                ]}
                reasonLabel={t('review.audit.reason')}
                submitLabel={t('review.audit.submit')}
                chooseMessage={t('review.audit.choose')}
                reasonMessage={t('review.audit.reasonRequired')}
                pending={audit.isPending}
                serverReasonError={auditErrors.get('/reason')}
                onSubmit={(outcome, reason) => {
                  setNotice(null);
                  audit.mutate({ etag, outcome, reason });
                }}
              />
              {audit.isError && auditErrors.size === 0 ? (
                <Failure error={audit.error} failedKey="review.audit.failed" onReload={reload} />
              ) : null}
            </section>
          ) : null}
        </div>
      </div>
    </section>
  );
}
