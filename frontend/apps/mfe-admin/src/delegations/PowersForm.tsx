import type { CatalogProduct, CommissionAcquisition, DelegationPowers, HolderType } from '@skyrocket/api-client';
import { Button } from '@skyrocket/design-system';
import { useTranslation } from '@skyrocket/i18n/react';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { useState, type FormEvent } from 'react';
import { useApi } from '../api';
import { CheckboxField, fieldErrors, ProblemAlert, problemOf, SelectField, TextField } from '../fields';
import { today } from './format';

const SHOWN = new Set([
  '/validFrom',
  '/powers/products',
  '/powers/maxSumInsured',
  '/powers/maxDiscountPercent',
  '/powers/referralLevel',
  '/powers/maxClaimPayment',
  '/commission',
  '/commission/acquisition',
]);

const ACQUISITIONS: readonly CommissionAcquisition[] = ['ISSUANCE', 'COLLECTION'];

/** Plafond saisi : un champ vide est absent de la requête, c'est-à-dire sans limite. */
function ceiling(value: string): string | undefined {
  const trimmed = value.trim().replace(/\s/g, '').replace(',', '.');
  return trimmed === '' ? undefined : trimmed;
}

/**
 * Proposition d'une délégation chiffrée et datée ; elle attendra l'approbation d'un second administrateur. Une
 * organisation intermédiaire (agence, point de vente, agent général, courtier) y porte aussi sa règle d'acquisition
 * des commissions (ADR-0050) ; sans règle, la commission est acquise à l'encaissement.
 */
export function PowersForm({
  holderType,
  holder,
  products,
  intermediary = false,
  onSubmitted,
  onCancel,
}: {
  holderType: HolderType;
  holder: string;
  products: readonly Pick<CatalogProduct, 'code' | 'name'>[];
  intermediary?: boolean;
  onSubmitted: () => void;
  onCancel: () => void;
}) {
  const { t } = useTranslation();
  const api = useApi();
  const queryClient = useQueryClient();
  const [validFrom, setValidFrom] = useState(today());
  const [selected, setSelected] = useState<string[]>([]);
  const [maxSumInsured, setMaxSumInsured] = useState('');
  const [maxDiscountPercent, setMaxDiscountPercent] = useState('');
  const [referralLevel, setReferralLevel] = useState('0');
  const [canIssue, setCanIssue] = useState(false);
  const [canCancel, setCanCancel] = useState(false);
  const [maxClaimPayment, setMaxClaimPayment] = useState('');
  const [acquisition, setAcquisition] = useState<CommissionAcquisition | ''>('');
  const submit = useMutation({
    mutationFn: () => {
      const sum = ceiling(maxSumInsured);
      const discount = ceiling(maxDiscountPercent);
      const claim = ceiling(maxClaimPayment);
      const powers: DelegationPowers = {
        products: products.map((product) => product.code).filter((code) => selected.includes(code)),
        ...(sum ? { maxSumInsured: sum } : {}),
        ...(discount ? { maxDiscountPercent: discount } : {}),
        referralLevel: Number(referralLevel),
        canIssue,
        canCancel,
        ...(claim ? { maxClaimPayment: claim } : {}),
      };
      const commission = intermediary && acquisition ? { commission: { acquisition } } : {};
      return api.submitDelegation({ holderType, holder, validFrom, powers, ...commission });
    },
    onSuccess: async () => {
      await queryClient.invalidateQueries({ queryKey: ['delegations'] });
      await queryClient.invalidateQueries({ queryKey: ['agreement'] });
      onSubmitted();
    },
  });
  const problem = problemOf(submit.error);
  const errors = fieldErrors(problem);
  const productsError = [...errors.entries()]
    .filter(([pointer]) => pointer.startsWith('/powers/products'))
    .map(([, message]) => message)
    .join(' ');
  const title = t('admin.delegations.proposeTo', { holder });
  const unlimited = t('admin.powers.emptyMeansUnlimited');

  function send(event: FormEvent) {
    event.preventDefault();
    submit.mutate();
  }

  return (
    <form aria-label={title} className="admin-form" onSubmit={send}>
      <h2>{title}</h2>
      <ProblemAlert problem={problem} shown={SHOWN} title={t('admin.form.failed')} />
      <TextField label={t('admin.delegations.validFrom')} type="date" value={validFrom} onChange={setValidFrom} required error={errors.get('/validFrom')} />
      <fieldset className="admin-roles">
        <legend>{t('admin.powers.products')}</legend>
        {products.map((product) => (
          <CheckboxField
            key={product.code}
            label={product.name}
            checked={selected.includes(product.code)}
            onChange={(checked) =>
              setSelected((current) => (checked ? [...current, product.code] : current.filter((code) => code !== product.code)))
            }
          />
        ))}
        {productsError ? <p className="admin-field-error">{productsError}</p> : null}
      </fieldset>
      <TextField label={t('admin.powers.maxSumInsured')} value={maxSumInsured} onChange={setMaxSumInsured} inputMode="decimal" hint={unlimited} error={errors.get('/powers/maxSumInsured')} />
      <TextField label={t('admin.powers.maxDiscountPercent')} value={maxDiscountPercent} onChange={setMaxDiscountPercent} inputMode="decimal" hint={unlimited} error={errors.get('/powers/maxDiscountPercent')} />
      <SelectField
        label={t('admin.powers.referralLevel')}
        value={referralLevel}
        onChange={setReferralLevel}
        options={['0', '1', '2', '3'].map((value) => ({ value, label: t(`admin.powers.referral.${value}`) }))}
        error={errors.get('/powers/referralLevel')}
      />
      <CheckboxField label={t('admin.powers.canIssue')} checked={canIssue} onChange={setCanIssue} />
      <CheckboxField label={t('admin.powers.canCancel')} checked={canCancel} onChange={setCanCancel} />
      <TextField label={t('admin.powers.maxClaimPayment')} value={maxClaimPayment} onChange={setMaxClaimPayment} inputMode="decimal" hint={unlimited} error={errors.get('/powers/maxClaimPayment')} />
      {intermediary ? (
        <SelectField
          label={t('admin.powers.acquisition')}
          value={acquisition}
          onChange={(value) => setAcquisition(value as CommissionAcquisition | '')}
          options={[
            { value: '', label: t('admin.powers.noAcquisitionRule') },
            ...ACQUISITIONS.map((value) => ({ value, label: t(`admin.powers.acquisitions.${value}`) })),
          ]}
          error={errors.get('/commission/acquisition') ?? errors.get('/commission')}
        />
      ) : null}
      <div className="admin-actions">
        <Button type="submit" disabled={submit.isPending}>
          {t('admin.delegations.submit')}
        </Button>
        <Button variant="ghost" onClick={onCancel}>
          {t('admin.form.cancel')}
        </Button>
      </div>
    </form>
  );
}
