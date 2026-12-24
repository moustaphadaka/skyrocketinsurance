import type { BrandWithEtag } from '@skyrocket/api-client';
import { Button, PageHeader } from '@skyrocket/design-system';
import { useTranslation } from '@skyrocket/i18n/react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useState, type FormEvent } from 'react';
import { useApi } from '../api';
import { fieldErrors, ProblemAlert, problemOf, TextField } from '../fields';

const COLOR = /^#[0-9A-Fa-f]{6}$/;
const SHOWN = new Set(['/displayName', '/primaryColor']);

/** Marque du locataire : nom affiché et couleur principale, avec aperçu. */
export function BrandPage() {
  const { t } = useTranslation();
  const api = useApi();
  const brand = useQuery({ queryKey: ['brand'], queryFn: () => api.getBrand() });

  if (brand.isPending) {
    return <p role="status">{t('admin.loading')}</p>;
  }
  if (brand.isError) {
    return <p role="alert">{t('admin.loadFailed')}</p>;
  }
  return (
    <section>
      <PageHeader title={t('admin.brand.title')} subtitle={t('admin.brand.subtitle')} />
      <BrandForm current={brand.data} />
    </section>
  );
}

/** Les champs partent de la marque lue une fois ; l'ETag suit la dernière version enregistrée. */
function BrandForm({ current }: { current: BrandWithEtag }) {
  const { t } = useTranslation();
  const api = useApi();
  const queryClient = useQueryClient();
  const [displayName, setDisplayName] = useState(current.brand.displayName);
  const [primaryColor, setPrimaryColor] = useState(current.brand.primaryColor);
  const [saved, setSaved] = useState(false);
  const save = useMutation({
    mutationFn: () => api.updateBrand({ displayName, primaryColor: primaryColor.toUpperCase() }, current.etag),
    onSuccess: (updated) => {
      queryClient.setQueryData(['brand'], updated);
      setSaved(true);
    },
  });
  const problem = problemOf(save.error);
  const errors = fieldErrors(problem);
  const swatch = COLOR.test(primaryColor) ? primaryColor : current.brand.primaryColor;

  function submit(event: FormEvent) {
    event.preventDefault();
    setSaved(false);
    save.mutate();
  }

  return (
    <form aria-label={t('admin.brand.title')} className="admin-form" onSubmit={submit}>
      <ProblemAlert problem={problem} shown={SHOWN} title={t('admin.form.failed')} />
      <TextField label={t('admin.brand.displayName')} value={displayName} onChange={setDisplayName} required maxLength={80} error={errors.get('/displayName')} />
      <TextField label={t('admin.brand.primaryColor')} value={primaryColor} onChange={setPrimaryColor} required maxLength={7} error={errors.get('/primaryColor')} hint={t('admin.brand.colorHint')} />
      <figure aria-label={t('admin.brand.preview')} className="admin-brand-preview">
        <div data-testid="brand-swatch" className="admin-brand-bar" style={{ backgroundColor: swatch }}>
          <span>{displayName}</span>
        </div>
        <figcaption className="admin-hint">{t('admin.brand.previewHint')}</figcaption>
      </figure>
      <div className="admin-actions">
        <Button type="submit" disabled={save.isPending}>
          {t('admin.brand.save')}
        </Button>
      </div>
      {saved ? <p role="status">{t('admin.brand.saved')}</p> : null}
    </form>
  );
}
