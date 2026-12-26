import type { Attestation, AttestationStatus } from '@skyrocket/api-client';
import { Button, StatusBadge, type StatusTone } from '@skyrocket/design-system';
import { useTranslation } from '@skyrocket/i18n/react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useId, useState } from 'react';
import { useApi } from '../api';
import { dateTime, day, messageOf, problemOf } from '../format';
import { Facts, Section } from '../sections';

/** Longueur maximale du motif d'annulation (contrat attestation.yaml). */
const MAX_REASON = 500;

const TONES: Record<AttestationStatus, StatusTone> = {
  VALID: 'success',
  NOT_YET_VALID: 'info',
  EXPIRED: 'neutral',
  REVOKED: 'danger',
};

/**
 * Attestation d'assurance du contrat (§5.9) : numéro, état, plaque, période, assureur, lien de vérification publique
 * (celui du QR code) et, pour l'administrateur (lien {@code revoke}), annulation avec un motif.
 */
export function AttestationPanel({ policyId }: { policyId: string }) {
  const { t } = useTranslation();
  const api = useApi();
  const loaded = useQuery({
    queryKey: ['attestation', policyId],
    queryFn: async () => {
      try {
        return await api.getPolicyAttestation(policyId);
      } catch (error) {
        // Contrat émis avant les attestations : aucune n'existe, ce n'est pas une erreur.
        if (problemOf(error)?.status === 404) {
          return null;
        }
        throw error;
      }
    },
  });
  return (
    <Section title={t('subscription.policy.attestation.title')}>
      {loaded.isLoading ? (
        <p role="status">{t('subscription.loading')}</p>
      ) : loaded.isError ? (
        <p role="alert" className="subscription-error">
          {t('subscription.loadFailed', { message: messageOf(loaded.error) })}
        </p>
      ) : loaded.data ? (
        <AttestationView attestation={loaded.data.attestation} etag={loaded.data.etag} policyId={policyId} />
      ) : (
        <p className="subscription-hint">{t('subscription.policy.attestation.none')}</p>
      )}
    </Section>
  );
}

function AttestationView({ attestation, etag, policyId }: { attestation: Attestation; etag: string; policyId: string }) {
  const { t, locale } = useTranslation();
  const from = day(attestation.startsAt.slice(0, 10), locale);
  const to = day(attestation.endsOn, locale);
  return (
    <>
      <p className="subscription-quote-status subscription-attestation-status">
        <StatusBadge tone={TONES[attestation.status]}>
          {t(`subscription.policy.attestation.statuses.${attestation.status}`)}
        </StatusBadge>{' '}
        <span className="subscription-hint">
          {t('subscription.policy.attestation.issued', { date: dateTime(attestation.issuedAt, locale), user: attestation.issuedBy })}
        </span>
      </p>
      <Facts
        facts={[
          [t('subscription.policy.attestation.number'), attestation.number],
          [t('subscription.policy.attestation.plate'), attestation.plate ?? t('subscription.policy.attestation.noPlate')],
          [t('subscription.policy.attestation.period'), t('subscription.policy.attestation.periodValue', { from, to })],
          [t('subscription.policy.attestation.insurer'), attestation.insurer],
          [
            t('subscription.policy.attestation.revokedAt'),
            attestation.revokedAt
              ? t('subscription.policy.attestation.revokedBy', {
                  date: dateTime(attestation.revokedAt, locale),
                  user: attestation.revokedBy ?? t('subscription.none'),
                })
              : undefined,
          ],
          [t('subscription.policy.attestation.reason'), attestation.revocationReason],
        ]}
      />
      <p>
        <a href={attestation.verificationUrl} target="_blank" rel="noopener noreferrer">
          {t('subscription.policy.attestation.verify')}{' '}
          <span className="subscription-hint">{t('subscription.policy.attestation.newTab')}</span>
        </a>
      </p>
      <p className="subscription-hint">{t('subscription.policy.attestation.verifyHelp')}</p>
      {attestation._links.revoke ? <Revocation attestation={attestation} etag={etag} policyId={policyId} /> : null}
    </>
  );
}

function Revocation({ attestation, etag, policyId }: { attestation: Attestation; etag: string; policyId: string }) {
  const { t } = useTranslation();
  const api = useApi();
  const queryClient = useQueryClient();
  const id = useId();
  const [open, setOpen] = useState(false);
  const [reason, setReason] = useState('');
  const [missing, setMissing] = useState(false);
  const revoke = useMutation({
    mutationFn: (motive: string) => api.revokeAttestation(attestation.id, etag, motive),
    onSuccess: (result) => {
      queryClient.setQueryData(['attestation', policyId], result);
      return queryClient.invalidateQueries({ queryKey: ['attestation', policyId] });
    },
    // Attestation changée entre-temps (412) : relire pour montrer son état actuel.
    onError: (error) =>
      problemOf(error)?.status === 412 ? queryClient.invalidateQueries({ queryKey: ['attestation', policyId] }) : undefined,
  });

  if (!open) {
    return (
      <div className="subscription-actions">
        <Button variant="secondary" onClick={() => setOpen(true)}>
          {t('subscription.policy.attestation.revoke')}
        </Button>
      </div>
    );
  }

  const confirm = () => {
    const motive = reason.trim();
    if (motive === '') {
      setMissing(true);
      return;
    }
    revoke.mutate(motive);
  };

  return (
    <div className="subscription-notice">
      <p className="subscription-hint">{t('subscription.policy.attestation.revokeHelp')}</p>
      <div className="subscription-field">
        <label>
          {t('subscription.policy.attestation.reasonLabel')}
          <textarea
            rows={3}
            maxLength={MAX_REASON}
            value={reason}
            onChange={(event) => {
              setReason(event.target.value);
              setMissing(false);
              revoke.reset();
            }}
            aria-invalid={missing}
            aria-describedby={missing ? `${id}-error` : undefined}
          />
        </label>
        {missing ? (
          <p id={`${id}-error`} className="subscription-field-error">
            {t('subscription.policy.attestation.reasonRequired')}
          </p>
        ) : null}
      </div>
      {revoke.isError ? (
        <p role="alert" className="subscription-error">
          {t('subscription.policy.attestation.revokeFailed', { message: messageOf(revoke.error) })}
        </p>
      ) : null}
      <div className="subscription-actions">
        <Button disabled={revoke.isPending} onClick={confirm}>
          {t('subscription.policy.attestation.confirm')}
        </Button>
        <Button
          variant="secondary"
          disabled={revoke.isPending}
          onClick={() => {
            setOpen(false);
            setReason('');
            setMissing(false);
            revoke.reset();
          }}
        >
          {t('subscription.policy.attestation.keep')}
        </Button>
      </div>
    </div>
  );
}
