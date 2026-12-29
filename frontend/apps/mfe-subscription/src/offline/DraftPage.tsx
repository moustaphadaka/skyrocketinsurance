import type { DocumentType } from '@skyrocket/api-client';
import { Button, PageHeader } from '@skyrocket/design-system';
import { useTranslation } from '@skyrocket/i18n/react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useId, useState } from 'react';
import { Link, useParams } from 'react-router';
import { dateTime, day } from '../format';
import { Facts, Section } from '../sections';
import { addPiece, getDraft, removePiece, type OfflineDraft } from './drafts';
import { useOffline } from './OfflineContext';
import { PieceRefusedError, preparePiece } from './pieces';
import { SENT_KIND, type SentQuote } from './sync';

/** Types de pièce d'un dossier auto, comme le dépôt du serveur. */
const PIECE_TYPES: readonly DocumentType[] = ['IDENTITY', 'DRIVING_LICENCE', 'VEHICLE_REGISTRATION', 'VEHICLE_PHOTO'];

const draftKey = (id: string) => ['offline-draft', id] as const;

/** Brouillon de devis gardé sur l'appareil : ce qui a été saisi, ses pièces, et quand il partira. */
export function DraftPage() {
  const { t, locale } = useTranslation();
  const { id = '' } = useParams();
  const { vault } = useOffline();
  const kept = useQuery({
    queryKey: draftKey(id),
    queryFn: async () => (vault ? ((await getDraft(vault, id)) ?? null) : null),
  });
  // Brouillon envoyé pendant que la page était ouverte : elle mène au devis créé.
  const sent = useQuery({
    queryKey: [...draftKey(id), 'sent'],
    queryFn: async () => (vault ? ((await vault.get<SentQuote>(SENT_KIND, id)) ?? null) : null),
    enabled: kept.data === null,
  });

  if (kept.isLoading || (kept.data === null && sent.isLoading)) {
    return <p role="status">{t('subscription.loading')}</p>;
  }
  const draft = kept.data;
  if (!draft) {
    const quote = sent.data;
    return (
      <>
        <PageHeader title={t('subscription.offline.draft.title')} {...(quote ? { subtitle: quote.partyName } : {})} />
        {quote ? (
          <>
            <p role="status" className="subscription-notice">
              {t('subscription.offline.draft.sent', { number: quote.quoteNumber })}
            </p>
            <p>
              <Link to={`/devis/${quote.quoteId}`}>
                {t('subscription.offline.draft.openQuote', { number: quote.quoteNumber })}
              </Link>
            </p>
          </>
        ) : (
          <p>{t('subscription.offline.draft.notFound')}</p>
        )}
      </>
    );
  }
  return (
    <>
      <PageHeader
        title={t('subscription.offline.draft.title')}
        subtitle={draft.partyName}
        actions={
          // Devis déjà créé (envoi partiel) : sa saisie se reprend sur le devis, plus sur l'appareil.
          draft.quoteId ? (
            <Link to={`/devis/${draft.quoteId}`}>
              {t('subscription.offline.draft.openQuote', { number: draft.quoteNumber ?? '' })}
            </Link>
          ) : (
            <Link to={`/devis/nouveau?client=${draft.partyId}&brouillon=${draft.id}`}>
              {t('subscription.offline.draft.resume')}
            </Link>
          )
        }
      />
      <p role="status" className="subscription-notice">
        {t(`subscription.offline.draft.statuses.${draft.status}`)}
      </p>
      <Section title={t('subscription.offline.draft.summary')}>
        <Facts
          facts={[
            [t('subscription.offline.draft.client'), draft.partyName],
            [t('subscription.offline.draft.product'), draft.productName],
            [t('subscription.offline.draft.plan'), draft.draft.plan],
            [
              t('subscription.offline.draft.effectiveDate'),
              draft.draft.effectiveDate ? day(draft.draft.effectiveDate, locale) : undefined,
            ],
            [t('subscription.offline.draft.capturedAt'), dateTime(draft.capturedAt, locale)],
          ]}
        />
      </Section>
      <DraftPieces draft={draft} />
    </>
  );
}

function DraftPieces({ draft }: { draft: OfflineDraft }) {
  const { t } = useTranslation();
  const { vault } = useOffline();
  const queryClient = useQueryClient();
  const typeId = useId();
  const fileId = useId();
  const [type, setType] = useState<DocumentType>('IDENTITY');
  const [alert, setAlert] = useState<string | null>(null);
  const label = (pieceType: DocumentType) => t(`subscription.offline.pieces.types.${pieceType}`);
  const refresh = (saved: OfflineDraft | undefined) => {
    setAlert(null);
    queryClient.setQueryData(draftKey(draft.id), saved ?? null);
    void queryClient.invalidateQueries({ queryKey: ['offline-drafts'] });
  };

  const add = useMutation({
    mutationFn: async ({ file, pieceType }: { file: File; pieceType: DocumentType }) => {
      const prepared = await preparePiece(file);
      return addPiece(
        vault!,
        draft.id,
        {
          id: crypto.randomUUID(),
          type: pieceType,
          fileName: prepared.fileName,
          mimeType: prepared.mimeType,
          size: prepared.content.size,
        },
        prepared.content,
      );
    },
    onSuccess: refresh,
    onError: (error) =>
      setAlert(
        t(
          error instanceof PieceRefusedError
            ? `subscription.offline.pieces.refused.${error.reason}`
            : 'subscription.offline.pieces.failed',
        ),
      ),
  });
  const remove = useMutation({
    mutationFn: (pieceId: string) => removePiece(vault!, draft.id, pieceId),
    onSuccess: refresh,
    onError: () => setAlert(t('subscription.offline.pieces.failed')),
  });

  return (
    <Section title={t('subscription.offline.pieces.title')}>
      {draft.pieces.length === 0 ? <p>{t('subscription.offline.pieces.none')}</p> : null}
      {draft.pieces.length > 0 ? (
        <ul className="subscription-documents" aria-label={t('subscription.offline.pieces.kept')}>
          {draft.pieces.map((piece) => (
            <li key={piece.id}>
              <span>
                {t('subscription.offline.pieces.item', {
                  label: label(piece.type),
                  name: piece.fileName,
                  size: Math.max(1, Math.round(piece.size / 1024)),
                })}
              </span>{' '}
              {piece.error ? (
                <span className="subscription-error">
                  {t('subscription.offline.pieces.refusedReason', { reason: piece.error })}
                </span>
              ) : null}{' '}
              <Button
                variant="secondary"
                aria-label={t('subscription.offline.pieces.remove', { label: label(piece.type) })}
                disabled={remove.isPending}
                onClick={() => remove.mutate(piece.id)}
              >
                {t('subscription.offline.pieces.removeShort')}
              </Button>
            </li>
          ))}
        </ul>
      ) : null}
      {alert ? (
        <p role="alert" className="subscription-error">
          {alert}
        </p>
      ) : null}
      <div className="subscription-field">
        <label htmlFor={typeId}>{t('subscription.offline.pieces.type')}</label>
        <select id={typeId} value={type} onChange={(event) => setType(event.target.value as DocumentType)}>
          {PIECE_TYPES.map((pieceType) => (
            <option key={pieceType} value={pieceType}>
              {label(pieceType)}
            </option>
          ))}
        </select>
      </div>
      <div className="subscription-field">
        <label htmlFor={fileId}>{t('subscription.offline.pieces.add')}</label>
        <input
          id={fileId}
          type="file"
          accept="image/*,application/pdf"
          capture="environment"
          disabled={add.isPending || !vault}
          onChange={(event) => {
            const file = event.target.files?.[0];
            event.target.value = '';
            if (file) {
              add.mutate({ file, pieceType: type });
            }
          }}
        />
        {add.isPending ? <p role="status">{t('subscription.offline.pieces.preparing')}</p> : null}
      </div>
    </Section>
  );
}
