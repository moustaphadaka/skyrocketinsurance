import { useTranslation } from '@skyrocket/i18n/react';
import { useEffect, useId, useRef, useState, type FormEvent, type KeyboardEvent } from 'react';
import { Button } from './components';

/** Demande de validation au nom d'une autre personne : motif et code personnel de l'administrateur. */
export interface OnBehalf {
  reason: string;
  code: string;
}

export interface OnBehalfDialogProps {
  /** Titre de la fenêtre : l'action faite au nom de l'autre (« Accepter au nom du client »). */
  title: string;
  /** Personne ou rôle remplacé (« Client », « Direction juridique »). */
  actingFor: string;
  /** Envoie la demande ; un rejet portant un problème RFC 9457 est affiché dans la fenêtre. */
  onConfirm: (onBehalf: OnBehalf) => Promise<void>;
  onClose: () => void;
  /** Page où l'administrateur définit son code, proposée quand il n'en a pas encore. */
  codePageHref?: string | undefined;
}

interface Problem {
  title?: string;
  detail?: string;
  code?: string;
  /** Erreurs de champ : le contrat les écrit { pointer, code, message } ; « detail » est lu aussi. */
  errors?: { pointer: string; message?: string; detail?: string }[];
}

interface Failure {
  reason?: string | undefined;
  code?: string | undefined;
  general?: string | undefined;
  codeNotSet?: boolean;
}

const MIN_REASON = 10;
const MAX_REASON = 500;

/** Lecture structurelle de l'erreur : ApiProblemError et tout objet qui porte un « problem ». */
function failureOf(error: unknown): Failure {
  const problem = (error as { problem?: Problem } | null)?.problem;
  if (!problem) {
    return { general: error instanceof Error ? error.message : String(error) };
  }
  const on = (pointer: string) => {
    const item = problem.errors?.find((candidate) => candidate.pointer === pointer);
    return item ? (item.message ?? item.detail) : undefined;
  };
  const reason = on('/onBehalf/reason');
  const code = on('/onBehalf/code');
  const failure: Failure = { reason, code, codeNotSet: problem.code === 'ADMIN_CODE_NOT_SET' };
  if (!reason && !code) {
    failure.general = problem.detail ?? problem.title;
  }
  return failure;
}

/**
 * Fenêtre partagée de validation « au nom de » (ADR-0049) : rappelle qui l'administrateur remplace, demande un
 * motif de 10 à 500 caractères et son code personnel. Le code n'est jamais gardé : le champ est vidé à chaque
 * échec.
 */
export function OnBehalfDialog({ title, actingFor, onConfirm, onClose, codePageHref }: OnBehalfDialogProps) {
  const { t } = useTranslation();
  const id = useId();
  const reasonRef = useRef<HTMLTextAreaElement>(null);
  const [reason, setReason] = useState('');
  const [code, setCode] = useState('');
  const [failure, setFailure] = useState<Failure>({});
  const [busy, setBusy] = useState(false);

  useEffect(() => {
    reasonRef.current?.focus();
  }, []);

  const submit = async (event: FormEvent) => {
    event.preventDefault();
    const stripped = reason.trim();
    if (stripped.length < MIN_REASON || stripped.length > MAX_REASON) {
      setFailure({ reason: t('onBehalf.reasonTooShort') });
      reasonRef.current?.focus();
      return;
    }
    setBusy(true);
    setFailure({});
    try {
      await onConfirm({ reason: stripped, code });
    } catch (error) {
      setFailure(failureOf(error));
      setCode('');
    } finally {
      setBusy(false);
    }
  };

  const onKeyDown = (event: KeyboardEvent) => {
    if (event.key === 'Escape') {
      event.stopPropagation();
      onClose();
    }
  };

  return (
    <div className="sr-dialog-backdrop">
      <div
        role="dialog"
        aria-modal="true"
        aria-labelledby={`${id}-title`}
        aria-describedby={`${id}-acting`}
        className="sr-dialog"
        onKeyDown={onKeyDown}
      >
        <h2 id={`${id}-title`}>{title}</h2>
        <p id={`${id}-acting`} className="sr-dialog-acting">
          {t('onBehalf.actingFor', { who: actingFor })}
        </p>
        <form onSubmit={(event) => void submit(event)} noValidate>
          <label htmlFor={`${id}-reason`}>{t('onBehalf.reason')}</label>
          <textarea
            id={`${id}-reason`}
            ref={reasonRef}
            value={reason}
            maxLength={MAX_REASON}
            rows={3}
            aria-invalid={failure.reason ? true : undefined}
            aria-describedby={`${id}-reason-hint${failure.reason ? ` ${id}-reason-error` : ''}`}
            onChange={(event) => setReason(event.target.value)}
          />
          <small id={`${id}-reason-hint`}>{t('onBehalf.reasonHint')}</small>
          {failure.reason ? (
            <p id={`${id}-reason-error`} className="sr-field-error">
              {failure.reason}
            </p>
          ) : null}
          <label htmlFor={`${id}-code`}>{t('onBehalf.code')}</label>
          <input
            id={`${id}-code`}
            type="password"
            inputMode="numeric"
            autoComplete="off"
            value={code}
            aria-invalid={failure.code ? true : undefined}
            aria-describedby={failure.code ? `${id}-code-error` : undefined}
            onChange={(event) => setCode(event.target.value)}
          />
          {failure.code ? (
            <p id={`${id}-code-error`} className="sr-field-error">
              {failure.code}
            </p>
          ) : null}
          {failure.general ? (
            <div role="alert" className="sr-dialog-alert">
              <p>{failure.general}</p>
              {failure.codeNotSet && codePageHref ? <a href={codePageHref}>{t('onBehalf.setCode')}</a> : null}
            </div>
          ) : null}
          <div className="sr-dialog-actions">
            <Button variant="ghost" onClick={onClose}>
              {t('onBehalf.cancel')}
            </Button>
            <Button type="submit" disabled={busy || code === ''}>
              {t('onBehalf.confirm')}
            </Button>
          </div>
        </form>
      </div>
    </div>
  );
}
