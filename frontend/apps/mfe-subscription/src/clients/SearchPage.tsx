import { Button, PageHeader, StatusBadge } from '@skyrocket/design-system';
import { useTranslation } from '@skyrocket/i18n/react';
import { useQuery } from '@tanstack/react-query';
import { useState, type FormEvent } from 'react';
import { Link, useSearchParams } from 'react-router';
import { useApi } from '../api';
import { day, messageOf, phone } from '../format';
import { kycTone, reasonsText } from './labels';

/**
 * Recherche de clients : un texte libre (nom, téléphone ou numéro de pièce) gardé dans l'adresse (?q=…), pour
 * retrouver les résultats en revenant d'une fiche.
 */
export function SearchPage() {
  const { t, locale } = useTranslation();
  const api = useApi();
  const [params, setParams] = useSearchParams();
  const query = (params.get('q') ?? '').trim();
  const [text, setText] = useState(params.get('q') ?? '');
  const [tooShort, setTooShort] = useState(false);
  const [submittedQuery, setSubmittedQuery] = useState(query);
  const results = useQuery({
    queryKey: ['parties', 'search', query],
    queryFn: () => api.searchParties({ text: query }),
    enabled: query.length >= 2,
  });
  const currentResults = submittedQuery === query;

  const submit = (event: FormEvent) => {
    event.preventDefault();
    const value = text.trim();
    setTooShort(value.length < 2);
    if (value.length >= 2) {
      setSubmittedQuery(value);
      setParams({ q: value });
    }
  };

  return (
    <>
      <PageHeader
        title={t('subscription.search.title')}
        subtitle={t('subscription.search.subtitle')}
        actions={
          <Link className="sr-button" data-variant="secondary" to="/clients/nouveau">
            {t('subscription.search.create')}
          </Link>
        }
      />
      <form role="search" className="subscription-search" onSubmit={submit}>
        <label className="subscription-field">
          {t('subscription.search.label')}
          <input type="search" value={text} onChange={(event) => setText(event.target.value)} />
        </label>
        <Button type="submit">{t('subscription.search.submit')}</Button>
      </form>
      {tooShort ? <p className="subscription-hint">{t('subscription.search.tooShort')}</p> : null}
      {currentResults && results.isLoading ? <p role="status">{t('subscription.loading')}</p> : null}
      {currentResults && results.isError ? (
        <p role="alert" className="subscription-error">
          {t('subscription.loadFailed', { message: messageOf(results.error) })}
        </p>
      ) : null}
      {currentResults && results.data && results.data.items.length === 0 ? <p>{t('subscription.search.empty')}</p> : null}
      {currentResults && results.data && results.data.items.length > 0 ? (
        <table className="subscription-table" aria-label={t('subscription.search.results')}>
          <thead>
            <tr>
              <th scope="col">{t('subscription.search.columns.name')}</th>
              <th scope="col">{t('subscription.search.columns.phone')}</th>
              <th scope="col">{t('subscription.search.columns.birthDate')}</th>
              <th scope="col">{t('subscription.search.columns.kyc')}</th>
              <th scope="col">{t('subscription.search.columns.matchedOn')}</th>
            </tr>
          </thead>
          <tbody>
            {results.data.items.map((item) => (
              <tr key={item.id}>
                <td>
                  <Link to={`/clients/${item.id}`}>{item.displayName}</Link>
                </td>
                <td>{item.primaryPhone ? phone(item.primaryPhone) : t('subscription.none')}</td>
                <td>{item.birthDate ? day(item.birthDate, locale) : t('subscription.none')}</td>
                <td>
                  <StatusBadge tone={kycTone(item.kycLevel)}>{t(`subscription.kyc.levels.${item.kycLevel}`)}</StatusBadge>
                </td>
                <td>{reasonsText(t, item.matchedOn)}</td>
              </tr>
            ))}
          </tbody>
        </table>
      ) : null}
    </>
  );
}
