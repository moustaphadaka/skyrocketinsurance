import { ApiProblemError, newIdempotencyKey, type CreateProductRequest, type Currency } from '@skyrocket/api-client';
import { Button, PageHeader } from '@skyrocket/design-system';
import { useTranslation } from '@skyrocket/i18n/react';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { useState, type FormEvent } from 'react';
import { Link, useNavigate } from 'react-router';
import { useApi } from '../api';
import { bilingual } from './definition-state';
import { CheckboxField, fieldErrors, SelectField, TextField } from './fields';
import { versionRoute } from './labels';

const LINES_OF_BUSINESS = ['AUTOMOBILE', 'DEUX_TROIS_ROUES', 'HABITATION'] as const;
const JURISDICTIONS = ['GN', 'SN', 'CI'] as const;
const CURRENCIES: Currency[] = ['GNF', 'XOF', 'USD', 'EUR'];
/** Devise proposée pour chaque pays (§3.6) : l'utilisateur peut en choisir une autre. */
const CURRENCY_OF: Record<(typeof JURISDICTIONS)[number], Currency> = { GN: 'GNF', SN: 'XOF', CI: 'XOF' };

interface Form {
  code: string;
  lineOfBusiness: (typeof LINES_OF_BUSINESS)[number];
  jurisdiction: (typeof JURISDICTIONS)[number];
  currency: Currency;
  nameFr: string;
  nameEn: string;
  thirdPartyCarrier: boolean;
}

const INITIAL: Form = {
  code: '',
  lineOfBusiness: 'AUTOMOBILE',
  jurisdiction: 'GN',
  currency: 'GNF',
  nameFr: '',
  nameEn: '',
  thirdPartyCarrier: true,
};

/** Création d'un produit et de son brouillon 1.0, puis ouverture de ce brouillon. */
export function NewProductPage() {
  const { t } = useTranslation();
  const api = useApi();
  const navigate = useNavigate();
  const queryClient = useQueryClient();
  const [form, setForm] = useState<Form>(INITIAL);
  const [idempotencyKey, setIdempotencyKey] = useState(newIdempotencyKey);
  const create = useMutation({
    mutationFn: () => {
      const request: CreateProductRequest = {
        code: form.code.trim(),
        lineOfBusiness: form.lineOfBusiness,
        jurisdiction: form.jurisdiction,
        currency: form.currency,
        name: bilingual(form.nameFr.trim(), form.nameEn.trim()),
        thirdPartyCarrier: form.thirdPartyCarrier,
      };
      return api.createProduct(request, idempotencyKey);
    },
    onSuccess: ({ version }) => {
      void queryClient.invalidateQueries({ queryKey: ['studio', 'versions'] });
      void navigate(versionRoute(version.code, version.number));
    },
  });

  function change(changes: Partial<Form>) {
    setForm((current) => ({ ...current, ...changes }));
    setIdempotencyKey(newIdempotencyKey());
  }

  function submit(event: FormEvent) {
    event.preventDefault();
    create.mutate();
  }

  const problem = create.error instanceof ApiProblemError ? create.error.problem : undefined;
  const errors = fieldErrors(problem);
  if (problem?.code === 'RESOURCE_ALREADY_EXISTS') {
    errors.set('/code', problem.detail ?? problem.title);
  }
  const placed = new Set(['/code', '/lineOfBusiness', '/jurisdiction', '/currency', '/name', '/name/fr', '/name/en', '/thirdPartyCarrier']);
  const unplaced = [...errors.entries()].filter(([pointer]) => !placed.has(pointer));
  // Le résumé n'apparaît que si une partie de l'erreur ne peut pas être montrée à côté d'un champ.
  const summary = create.isError && (unplaced.length > 0 || unplaced.length === errors.size);

  return (
    <>
      <PageHeader title={t('studio.newProduct.title')} subtitle={t('studio.newProduct.subtitle')} />
      <form className="studio-editor" onSubmit={submit} noValidate>
        {summary ? (
          <div role="alert" className="sr-remote-error">
            <strong>{problem?.title ?? t('studio.dialog.networkError')}</strong>
            {problem?.detail ? <p>{problem.detail}</p> : null}
            {unplaced.length > 0 ? (
              <ul>
                {unplaced.map(([pointer, message]) => (
                  <li key={pointer}>{message}</li>
                ))}
              </ul>
            ) : null}
          </div>
        ) : null}
        <div className="studio-grid">
          <TextField
            label={t('studio.newProduct.code')}
            value={form.code}
            required
            maxLength={40}
            error={errors.get('/code')}
            onChange={(code) => change({ code: code.toUpperCase() })}
          />
          <SelectField
            label={t('studio.newProduct.lineOfBusiness')}
            value={form.lineOfBusiness}
            error={errors.get('/lineOfBusiness')}
            options={LINES_OF_BUSINESS.map((value) => ({ value, label: t(`studio.lineOfBusiness.${value}`) }))}
            onChange={(lineOfBusiness) => change({ lineOfBusiness })}
          />
          <SelectField
            label={t('studio.newProduct.jurisdiction')}
            value={form.jurisdiction}
            error={errors.get('/jurisdiction')}
            options={JURISDICTIONS.map((value) => ({ value, label: t(`studio.jurisdiction.${value}`) }))}
            onChange={(jurisdiction) => change({ jurisdiction, currency: CURRENCY_OF[jurisdiction] })}
          />
          <SelectField
            label={t('studio.newProduct.currency')}
            value={form.currency}
            error={errors.get('/currency')}
            options={CURRENCIES.map((value) => ({ value, label: value }))}
            onChange={(currency) => change({ currency })}
          />
          <TextField
            label={t('studio.newProduct.nameFr')}
            value={form.nameFr}
            required
            error={errors.get('/name/fr') ?? errors.get('/name')}
            onChange={(nameFr) => change({ nameFr })}
          />
          <TextField
            label={t('studio.newProduct.nameEn')}
            value={form.nameEn}
            error={errors.get('/name/en')}
            onChange={(nameEn) => change({ nameEn })}
          />
          <CheckboxField
            label={t('studio.newProduct.thirdPartyCarrier')}
            checked={form.thirdPartyCarrier}
            error={errors.get('/thirdPartyCarrier')}
            onChange={(thirdPartyCarrier) => change({ thirdPartyCarrier })}
          />
        </div>
        <div className="studio-dialog-buttons">
          <Button type="submit" disabled={create.isPending}>
            {t('studio.newProduct.submit')}
          </Button>
          <Link to="/atelier" className="sr-button" data-variant="ghost">
            {t('studio.dialog.cancel')}
          </Link>
        </div>
      </form>
    </>
  );
}
