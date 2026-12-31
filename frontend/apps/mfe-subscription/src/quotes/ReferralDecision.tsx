import type { OnBehalf, Quote } from '@skyrocket/api-client';
import { Button } from '@skyrocket/design-system';
import { useTranslation } from '@skyrocket/i18n/react';
import { useId, useState } from 'react';
import { dateTime } from '../format';
import { OnBehalfStep, type OnBehalfRequest } from '../onBehalf';
import { Section } from '../sections';

/** Longueur maximale du commentaire de l'arbitre (contrat). */
const MAX_COMMENT = 1000;

/**
 * Où en est le devis face aux règles : renvoi en attente, renvoi accordé ou refusé (arbitre, date, commentaire),
 * ou refus par une règle d'exclusion (ses messages).
 */
export function ReferralNotice({ quote }: { quote: Quote }) {
  const { t, locale } = useTranslation();
  const referral = quote.referral;
  if (referral?.decidedBy && referral.decidedAt) {
    const declined = quote.status === 'DECLINED';
    const values = { level: referral.level, user: referral.decidedBy, date: dateTime(referral.decidedAt, locale) };
    return (
      <div className="subscription-referral">
        <p>{t(declined ? 'subscription.quote.referral.rejected' : 'subscription.quote.referral.approved', values)}</p>
        {referral.comment ? (
          <p>
            {t(declined ? 'subscription.quote.referral.reason' : 'subscription.quote.referral.comment', {
              comment: referral.comment,
            })}
          </p>
        ) : null}
      </div>
    );
  }
  if (quote.status === 'REFERRED' && referral) {
    return (
      <p className="subscription-referral">{t('subscription.quote.referral.pending', { level: referral.level })}</p>
    );
  }
  const exclusions = quote.rules.filter((rule) => rule.effect === 'EXCLUSION');
  if (quote.status === 'DECLINED' && exclusions.length > 0) {
    return (
      <p className="subscription-referral">
        {t('subscription.quote.referral.excluded', { reasons: exclusions.map((rule) => rule.message).join(' ') })}
      </p>
    );
  }
  return null;
}

/** Décision d'un renvoi ; « au nom de » quand l'administrateur arbitre pour la souscription. */
export type ReferralVerdict = 'approve' | 'reject';

interface DecisionProps {
  pending: boolean;
  /** Saisie modifiée à l'écran : l'arbitrage porte sur le devis tel qu'il a été renvoyé, il faut le recharger. */
  dirty: boolean;
  /** Liens du devis : arbitrage normal (approveReferral, rejectReferral) ou au nom de la souscription (…OnBehalf). */
  links: Quote['_links'];
  onApprove: (comment: string | undefined) => void;
  onReject: (reason: string) => void;
  /** Arbitrage au nom de la souscription : rejeté si l'API refuse, la fenêtre affiche l'erreur. */
  onBehalf: (verdict: ReferralVerdict, comment: string | undefined, onBehalf: OnBehalf) => Promise<unknown>;
  onReload: () => void;
}

/**
 * Arbitrage d'un renvoi : accord avec un commentaire facultatif, ou refus avec un motif obligatoire ; à défaut de
 * délégation, l'administrateur arbitre au nom de la souscription (motif du recours et code personnel en plus).
 */
export function ReferralDecision({ pending, dirty, links, onApprove, onReject, onBehalf, onReload }: DecisionProps) {
  const { t } = useTranslation();
  const id = useId();
  const [rejecting, setRejecting] = useState<'normal' | 'onBehalf' | null>(null);
  const [comment, setComment] = useState('');
  const [missing, setMissing] = useState(false);
  const [dialog, setDialog] = useState<OnBehalfRequest | null>(null);
  const blocked = pending || dirty;
  const describedBy = missing ? `${id}-error` : rejecting ? undefined : `${id}-hint`;
  const onlyOnBehalf = !links.approveReferral && !links.rejectReferral;
  const actingFor = t('subscription.onBehalf.who.UNDERWRITER');

  const reject = () => {
    const reason = comment.trim();
    if (reason === '') {
      setMissing(true);
      return;
    }
    if (rejecting === 'onBehalf') {
      setDialog({
        title: t('subscription.quote.referral.rejectOnBehalfTitle'),
        actingFor,
        run: (request) => onBehalf('reject', reason, request),
      });
      return;
    }
    onReject(reason);
  };
  const approveOnBehalf = () => {
    const text = comment.trim() === '' ? undefined : comment.trim();
    setDialog({
      title: t('subscription.quote.referral.approveOnBehalfTitle'),
      actingFor,
      run: (request) => onBehalf('approve', text, request),
    });
  };

  return (
    <Section title={t('subscription.quote.referral.title')}>
      <p className="subscription-hint">
        {t(onlyOnBehalf ? 'subscription.quote.referral.helpOnBehalf' : 'subscription.quote.referral.help')}
      </p>
      <div className="subscription-field">
        <label>
          {t(rejecting ? 'subscription.quote.referral.reasonLabel' : 'subscription.quote.referral.commentLabel')}
          <textarea
            rows={3}
            maxLength={MAX_COMMENT}
            value={comment}
            onChange={(event) => {
              setComment(event.target.value);
              setMissing(false);
            }}
            aria-invalid={missing}
            aria-describedby={describedBy}
          />
        </label>
        {rejecting ? null : (
          <p id={`${id}-hint`} className="subscription-hint">
            {t('subscription.quote.referral.commentHint')}
          </p>
        )}
        {missing ? (
          <p id={`${id}-error`} className="subscription-field-error">
            {t('subscription.quote.referral.reasonRequired')}
          </p>
        ) : null}
      </div>
      {dirty ? (
        <div className="subscription-notice">
          <p className="subscription-hint">{t('subscription.quote.referral.dirty')}</p>
          <Button variant="secondary" onClick={onReload}>
            {t('subscription.quote.reload')}
          </Button>
        </div>
      ) : null}
      <div className="subscription-actions">
        {rejecting ? (
          <>
            <Button disabled={blocked} onClick={reject}>
              {t(
                rejecting === 'onBehalf'
                  ? 'subscription.quote.referral.confirmRejectOnBehalf'
                  : 'subscription.quote.referral.confirmReject',
              )}
            </Button>
            <Button
              variant="ghost"
              onClick={() => {
                setRejecting(null);
                setMissing(false);
              }}
            >
              {t('subscription.quote.referral.back')}
            </Button>
          </>
        ) : (
          <>
            {links.approveReferral ? (
              <Button disabled={blocked} onClick={() => onApprove(comment.trim() === '' ? undefined : comment.trim())}>
                {t('subscription.quote.referral.approve')}
              </Button>
            ) : null}
            {links.rejectReferral ? (
              <Button variant="secondary" disabled={blocked} onClick={() => setRejecting('normal')}>
                {t('subscription.quote.referral.reject')}
              </Button>
            ) : null}
            {links.approveReferralOnBehalf ? (
              <Button variant="secondary" disabled={blocked} onClick={approveOnBehalf}>
                {t('subscription.quote.referral.approveOnBehalf')}
              </Button>
            ) : null}
            {links.rejectReferralOnBehalf ? (
              <Button variant="secondary" disabled={blocked} onClick={() => setRejecting('onBehalf')}>
                {t('subscription.quote.referral.rejectOnBehalf')}
              </Button>
            ) : null}
          </>
        )}
      </div>
      <OnBehalfStep request={dialog} onClose={() => setDialog(null)} />
    </Section>
  );
}
