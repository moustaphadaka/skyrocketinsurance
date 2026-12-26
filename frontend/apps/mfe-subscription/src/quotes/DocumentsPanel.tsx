import type { DocumentPiece, DocumentPieceDecision, PieceStatus, Quote, QuoteDocuments } from '@skyrocket/api-client';
import { Button, StatusBadge, type StatusTone } from '@skyrocket/design-system';
import { useTranslation } from '@skyrocket/i18n/react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useId, useState } from 'react';
import { useApi } from '../api';
import { dateTime, messageOf, problemOf } from '../format';
import { Section } from '../sections';

/** Formats acceptés par le dépôt : photo JPEG ou PNG, ou PDF. */
const ACCEPT = 'image/jpeg,image/png,application/pdf';
const REASON_MAX = 500;
/** Statuts où le dossier reçoit encore des pièces (comme le service). */
const OPEN = new Set(['DRAFT', 'PRICED', 'REFERRED', 'ISSUED', 'ACCEPTED', 'TRANSFERRED', 'READY_TO_BIND']);
/** Champs lus affichés pour une pièce validée, dans cet ordre, quand l'IA les a lus. */
const SHOWN_FIELDS = ['surname', 'givenNames', 'documentNumber', 'licenceNumber', 'plate', 'vin', 'ownerName'];

const TONES: Record<PieceStatus, StatusTone> = {
  PENDING: 'info',
  VALIDATED: 'success',
  REJECTED: 'danger',
  TO_REVIEW: 'warning',
  SUPERSEDED: 'neutral',
};

const queryKey = (quoteId: string) => ['quote-documents', quoteId] as const;
const analysing = (documents: QuoteDocuments | undefined) =>
  documents?.requirements.some((requirement) => requirement.piece?.status === 'PENDING') ?? false;

/** Pièces du dossier du devis, relues toutes les 2 s tant qu'une pièce est en analyse. */
export function useQuoteDocuments(quoteId: string) {
  const api = useApi();
  return useQuery({
    queryKey: queryKey(quoteId),
    queryFn: () => api.getQuoteDocuments(quoteId),
    refetchInterval: (query) => (analysing(query.state.data) ? 2_000 : false),
  });
}

/** Libellés des pièces obligatoires pas encore validées (vide si le dossier est complet ou inconnu). */
export function missingPieces(documents: QuoteDocuments | undefined): string[] {
  if (!documents || documents.complete) {
    return [];
  }
  return documents.requirements
    .filter((requirement) => requirement.required && requirement.piece?.status !== 'VALIDATED')
    .map((requirement) => requirement.label);
}

/**
 * Pièces du dossier (§5.3, ADR-0012) : une ligne par pièce exigée par la politique du produit, avec son état, la
 * consigne de l'IA ou de l'agent, les champs lus, le dépôt d'un fichier tant que le devis est ouvert et, pour une
 * pièce à vérifier ou refusée, la décision motivée d'un agent habilité. Sans politique, la section n'apparaît pas.
 */
export function DocumentsPanel({ quote }: { quote: Quote }) {
  const { t } = useTranslation();
  const documents = useQuoteDocuments(quote.id);
  if (!documents.data?.policy) {
    return null;
  }
  const open = OPEN.has(quote.status);
  return (
    <Section title={t('subscription.quote.documents.title')}>
      <ul className="subscription-documents">
        {documents.data.requirements.map((requirement) => (
          <li key={requirement.type}>
            <PieceRow
              quoteId={quote.id}
              type={requirement.type}
              label={requirement.label}
              required={requirement.required}
              piece={requirement.piece}
              open={open}
            />
          </li>
        ))}
      </ul>
    </Section>
  );
}

function PieceRow({
  quoteId,
  type,
  label,
  required,
  piece,
  open,
}: {
  quoteId: string;
  type: QuoteDocuments['requirements'][number]['type'];
  label: string;
  required: boolean;
  piece: DocumentPiece | undefined;
  open: boolean;
}) {
  const { t, locale } = useTranslation();
  const api = useApi();
  const queryClient = useQueryClient();
  const inputId = useId();
  const [alert, setAlert] = useState<string | null>(null);
  const upload = useMutation({
    mutationFn: (file: File) => api.uploadQuoteDocument(quoteId, type, file, file.name),
    onSuccess: async (saved) => {
      setAlert(null);
      queryClient.setQueryData<QuoteDocuments>(queryKey(quoteId), (current) =>
        current
          ? {
              ...current,
              complete: false,
              requirements: current.requirements.map((requirement) =>
                requirement.type === type ? { ...requirement, piece: saved.piece } : requirement,
              ),
            }
          : current,
      );
      await queryClient.invalidateQueries({ queryKey: queryKey(quoteId) });
    },
    onError: (error) => setAlert(t('subscription.quote.documents.uploadFailed', { message: messageOf(error) })),
  });
  const shownFields = piece?.status === 'VALIDATED' ? fieldsOf(piece) : [];
  return (
    <div className="subscription-document">
      <p>
        <strong>{label}</strong>{' '}
        <StatusBadge tone={piece ? TONES[piece.status] : 'neutral'}>
          {t(piece ? `subscription.quote.documents.statuses.${piece.status}` : 'subscription.quote.documents.missing')}
        </StatusBadge>
        {required ? null : <span className="subscription-hint"> {t('subscription.quote.documents.optional')}</span>}
      </p>
      {piece ? (
        <p className="subscription-hint">
          {t('subscription.quote.documents.uploaded', {
            file: piece.fileName,
            date: dateTime(piece.uploadedAt, locale),
            user: piece.uploadedBy,
          })}
          {piece.decidedBy && piece.decidedAt && piece.status !== 'PENDING'
            ? ` ${t('subscription.quote.documents.decided', { date: dateTime(piece.decidedAt, locale), user: piece.decidedBy })}`
            : ''}
        </p>
      ) : null}
      {piece?.instruction && (piece.status === 'REJECTED' || piece.status === 'TO_REVIEW') ? (
        <p className="subscription-document-instruction">{piece.instruction}</p>
      ) : null}
      {piece?.reason && piece.status === 'VALIDATED' ? (
        <p className="subscription-hint">{t('subscription.quote.documents.reason', { reason: piece.reason })}</p>
      ) : null}
      {shownFields.length > 0 ? (
        <dl className="subscription-facts">
          {shownFields.map((field) => (
            <div key={field.name}>
              <dt>{t(`subscription.quote.documents.fields.${field.name}`)}</dt>
              <dd>{field.value}</dd>
            </div>
          ))}
        </dl>
      ) : null}
      {piece?._links.decide ? <PieceDecision quoteId={quoteId} piece={piece} /> : null}
      {alert ? (
        <p role="alert" className="subscription-error">
          {alert}
        </p>
      ) : null}
      {open ? (
        <div className="subscription-field">
          <label htmlFor={inputId}>{t('subscription.quote.documents.upload', { label })}</label>
          <input
            id={inputId}
            type="file"
            accept={ACCEPT}
            disabled={upload.isPending}
            onChange={(event) => {
              const file = event.target.files?.[0];
              event.target.value = '';
              if (file) {
                upload.mutate(file);
              }
            }}
          />
          {upload.isPending ? <p role="status">{t('subscription.quote.documents.sending')}</p> : null}
        </div>
      ) : null}
    </div>
  );
}

function fieldsOf(piece: DocumentPiece) {
  return SHOWN_FIELDS.flatMap((name) => {
    const field = piece.fields.find((candidate) => candidate.name === name);
    return field?.value ? [{ name, value: field.value }] : [];
  });
}

/** Validation ou refus motivé d'une pièce par un agent, sous If-Match (version de la pièce). */
function PieceDecision({ quoteId, piece }: { quoteId: string; piece: DocumentPiece }) {
  const { t } = useTranslation();
  const api = useApi();
  const queryClient = useQueryClient();
  const id = useId();
  const [decision, setDecision] = useState<DocumentPieceDecision | null>(null);
  const [reason, setReason] = useState('');
  const [missing, setMissing] = useState(false);
  const [alert, setAlert] = useState<string | null>(null);
  const decide = useMutation({
    mutationFn: (chosen: { decision: DocumentPieceDecision; reason: string }) =>
      api.decideQuoteDocument(quoteId, piece.id, `"${piece.version}"`, chosen.decision, chosen.reason),
    onSuccess: async () => {
      setDecision(null);
      setReason('');
      await queryClient.invalidateQueries({ queryKey: queryKey(quoteId) });
    },
    onError: async (error) => {
      const status = problemOf(error)?.status;
      setAlert(
        status === 412 || status === 409
          ? t('subscription.quote.documents.stale')
          : t('subscription.quote.documents.decisionFailed', { message: messageOf(error) }),
      );
      if (status === 412 || status === 409) {
        setDecision(null);
        await queryClient.invalidateQueries({ queryKey: queryKey(quoteId) });
      }
    },
  });
  const confirm = () => {
    const motif = reason.trim();
    if (motif === '') {
      setMissing(true);
      return;
    }
    if (decision) {
      decide.mutate({ decision, reason: motif });
    }
  };
  const start = (chosen: DocumentPieceDecision) => {
    setAlert(null);
    setMissing(false);
    setDecision(chosen);
  };
  return (
    <div className="subscription-document-decision">
      {alert ? (
        <p role="alert" className="subscription-error">
          {alert}
        </p>
      ) : null}
      {decision ? (
        <>
          <div className="subscription-field">
            <label>
              {t('subscription.quote.documents.reasonLabel')}
              <textarea
                rows={2}
                maxLength={REASON_MAX}
                value={reason}
                onChange={(event) => {
                  setReason(event.target.value);
                  setMissing(false);
                }}
                aria-invalid={missing}
                aria-describedby={missing ? `${id}-error` : undefined}
              />
            </label>
            {missing ? (
              <p id={`${id}-error`} className="subscription-field-error">
                {t('subscription.quote.documents.reasonRequired')}
              </p>
            ) : null}
          </div>
          <div className="subscription-row">
            <Button disabled={decide.isPending} onClick={confirm}>
              {t('subscription.quote.documents.confirm')}
            </Button>
            <Button variant="ghost" disabled={decide.isPending} onClick={() => setDecision(null)}>
              {t('subscription.quote.documents.cancel')}
            </Button>
          </div>
        </>
      ) : (
        <div className="subscription-row">
          <Button variant="secondary" onClick={() => start('VALIDATED')}>
            {t('subscription.quote.documents.validate')}
          </Button>
          <Button variant="secondary" onClick={() => start('REJECTED')}>
            {t('subscription.quote.documents.reject')}
          </Button>
        </div>
      )}
    </div>
  );
}
