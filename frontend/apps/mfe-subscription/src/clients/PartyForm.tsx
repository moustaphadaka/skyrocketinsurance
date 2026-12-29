import type { ConsentPurpose, IdentifierType, PartyKind, PartySummary, PartyWithEtag, Problem } from '@skyrocket/api-client';
import { Button, PageHeader } from '@skyrocket/design-system';
import { useTranslation } from '@skyrocket/i18n/react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useId, useState, type FormEvent, type ReactNode } from 'react';
import { Link, useNavigate, useParams } from 'react-router';
import { useApi } from '../api';
import { messageOf, problemOf } from '../format';
import { DuplicateAlert } from './DuplicateAlert';
import {
  CONSENT_PURPOSES,
  consentsInput,
  DIAL_CODES,
  draftFromParty,
  emptyDraft,
  emptyIdentifier,
  emptyPhone,
  formPointer,
  localErrors,
  partyInput,
  type ConsentChoices,
  type PartyDraft,
} from './party-form-state';

const IDENTIFIER_TYPES: readonly IdentifierType[] = ['NATIONAL_ID', 'PASSPORT', 'DRIVING_LICENCE', 'RCCM', 'TAX_ID'];
const COUNTRIES = ['GN', 'SN', 'CI', 'ML', 'SL', 'LR', 'FR'] as const;
const NO_CONSENT: ConsentChoices = { DATA_PROCESSING: false, MARKETING: false, AUTOMATED_DOCUMENT_PROCESSING: false };

/** Champs du formulaire sous lesquels une erreur de l'API s'affiche ; les autres vont dans l'alerte générale. */
const SHOWN = [
  /^\/person\/(firstName|lastName|birthDate|gender)$/,
  /^\/organization\/(legalName|legalForm)$/,
  /^\/phones(\/\d+)?$/,
  /^\/email$/,
  /^\/identifiers\/\d+(\/(type|country|value|validUntil))?$/,
  /^\/address(\/(divisionCode|line|latitude|longitude|plusCode))?$/,
  /^\/(kind|preferredLanguage|preferredChannel|consents)$/,
];

/** Erreurs d'un problème 400, rattachées aux champs du formulaire. */
function serverErrors(problem: Problem | undefined, draft: PartyDraft): Map<string, string> {
  const errors = new Map<string, string>();
  for (const error of problem?.errors ?? []) {
    const pointer = formPointer(error.pointer, draft);
    const known = errors.get(pointer);
    errors.set(pointer, known ? `${known} ${error.message}` : error.message);
  }
  return errors;
}

/** Propriétés d'accessibilité d'un champ en erreur, et le message à afficher sous lui. */
function useFieldError(errors: ReadonlyMap<string, string>) {
  const prefix = useId();
  const idOf = (pointer: string) => `${prefix}${pointer.replaceAll('/', '-')}`;
  return {
    props: (pointer: string) =>
      errors.has(pointer) ? { 'aria-invalid': true, 'aria-describedby': idOf(pointer) } : { 'aria-invalid': false },
    message: (pointer: string) =>
      errors.has(pointer) ? (
        <p id={idOf(pointer)} className="subscription-field-error">
          {errors.get(pointer)}
        </p>
      ) : null,
  };
}

interface PartyFormProps {
  mode: 'create' | 'edit';
  initial: PartyDraft;
  pending: boolean;
  errors: ReadonlyMap<string, string>;
  /** Alerte affichée au-dessus des boutons (doublons, conflit, échec). */
  notice?: ReactNode;
  cancelTo: string;
  onSubmit: (draft: PartyDraft, consents: ConsentChoices) => void;
  /** Toute modification de la saisie : la page oublie alors l'alerte de doublon devenue caduque. */
  onEdit?: () => void;
}

/** Saisie d'un client : nature, identité, téléphones, e-mail, pièces, adresse, langue et, à la création, consentements. */
export function PartyForm({ mode, initial, pending, errors: remote, notice, cancelTo, onSubmit, onEdit }: PartyFormProps) {
  const { t, locale } = useTranslation();
  const [draft, setDraft] = useState(initial);
  const [consents, setConsents] = useState<ConsentChoices>(NO_CONSENT);
  const [local, setLocal] = useState<Map<string, string>>(new Map());
  const errors = new Map([...remote, ...local]);
  const field = useFieldError(errors);
  const others = [...errors].filter(([pointer]) => !SHOWN.some((shown) => shown.test(pointer)));

  const edit = (change: Partial<PartyDraft>) => {
    setDraft((current) => ({ ...current, ...change }));
    onEdit?.();
  };
  const submit = (event: FormEvent) => {
    event.preventDefault();
    const found = localErrors(draft, mode === 'create' ? consents : undefined, locale);
    setLocal(found);
    if (found.size === 0) {
      onSubmit(draft, consents);
    }
  };

  return (
    <form className="subscription-form" onSubmit={submit} noValidate>
      <fieldset className="subscription-choices">
        <legend>{t('subscription.form.kind')}</legend>
        {(['PERSON', 'ORGANIZATION'] as const satisfies readonly PartyKind[]).map((kind) => (
          <label key={kind}>
            <input
              type="radio"
              name="kind"
              value={kind}
              checked={draft.kind === kind}
              disabled={mode === 'edit'}
              onChange={() => edit({ kind })}
            />{' '}
            {t(`subscription.form.kinds.${kind}`)}
          </label>
        ))}
        {field.message('/kind')}
      </fieldset>

      {draft.kind === 'PERSON' ? (
        <div className="subscription-columns">
          <div className="subscription-field">
            <label>
              {t('subscription.form.firstName')}
              <input value={draft.firstName} onChange={(event) => edit({ firstName: event.target.value })} {...field.props('/person/firstName')} />
            </label>
            {field.message('/person/firstName')}
          </div>
          <div className="subscription-field">
            <label>
              {t('subscription.form.lastName')}
              <input value={draft.lastName} onChange={(event) => edit({ lastName: event.target.value })} {...field.props('/person/lastName')} />
            </label>
            {field.message('/person/lastName')}
          </div>
          <div className="subscription-field">
            <label>
              {t('subscription.form.birthDate')}
              <input type="date" value={draft.birthDate} onChange={(event) => edit({ birthDate: event.target.value })} {...field.props('/person/birthDate')} />
            </label>
            {field.message('/person/birthDate')}
          </div>
          <div className="subscription-field">
            <label>
              {t('subscription.form.gender')}
              <select value={draft.gender} onChange={(event) => edit({ gender: event.target.value as PartyDraft['gender'] })} {...field.props('/person/gender')}>
                <option value="">{t('subscription.none')}</option>
                <option value="F">{t('subscription.party.genders.F')}</option>
                <option value="M">{t('subscription.party.genders.M')}</option>
              </select>
            </label>
            {field.message('/person/gender')}
          </div>
        </div>
      ) : (
        <div className="subscription-columns">
          <div className="subscription-field">
            <label>
              {t('subscription.form.legalName')}
              <input value={draft.legalName} onChange={(event) => edit({ legalName: event.target.value })} {...field.props('/organization/legalName')} />
            </label>
            {field.message('/organization/legalName')}
          </div>
          <div className="subscription-field">
            <label>
              {t('subscription.form.legalForm')}
              <input value={draft.legalForm} onChange={(event) => edit({ legalForm: event.target.value })} {...field.props('/organization/legalForm')} />
            </label>
            {field.message('/organization/legalForm')}
          </div>
        </div>
      )}

      <fieldset className="subscription-group">
        <legend>{t('subscription.form.phones')}</legend>
        <p className="subscription-hint">{t('subscription.form.phonesHint')}</p>
        {draft.phones.map((phone, index) => {
          const n = index + 1;
          const update = (change: Partial<typeof phone>) =>
            edit({ phones: draft.phones.map((other, at) => (at === index ? { ...other, ...change } : other)) });
          return (
            <div key={index} className="subscription-row">
              <div className="subscription-field">
                <label>
                  {t('subscription.form.dialCode')}
                  <select aria-label={t('subscription.form.dialCodeOf', { n })} value={phone.dialCode} onChange={(event) => update({ dialCode: event.target.value })}>
                    {DIAL_CODES.map((code) => (
                      <option key={code} value={code}>
                        {code}
                      </option>
                    ))}
                  </select>
                </label>
              </div>
              <div className="subscription-field subscription-grow">
                <label>
                  {t('subscription.form.phone', { n })}
                  <input type="tel" inputMode="tel" value={phone.number} onChange={(event) => update({ number: event.target.value })} {...field.props(`/phones/${index}`)} />
                </label>
                {field.message(`/phones/${index}`)}
              </div>
              <label className="subscription-check">
                <input type="checkbox" aria-label={t('subscription.form.whatsappOf', { n })} checked={phone.whatsapp} onChange={(event) => update({ whatsapp: event.target.checked })} />{' '}
                {t('subscription.form.whatsapp')}
              </label>
              {index > 0 ? (
                <Button variant="ghost" onClick={() => edit({ phones: draft.phones.filter((_, at) => at !== index) })}>
                  {t('subscription.form.removePhone', { n })}
                </Button>
              ) : null}
            </div>
          );
        })}
        {field.message('/phones')}
        <Button variant="secondary" onClick={() => edit({ phones: [...draft.phones, emptyPhone()] })}>
          {t('subscription.form.addPhone')}
        </Button>
        <div className="subscription-field">
          <label>
            {t('subscription.form.email')}
            <input type="email" value={draft.email} onChange={(event) => edit({ email: event.target.value })} {...field.props('/email')} />
          </label>
          {field.message('/email')}
        </div>
      </fieldset>

      <fieldset className="subscription-group">
        <legend>{t('subscription.form.identifiers')}</legend>
        {draft.identifiers.map((identifier, index) => {
          const n = index + 1;
          const pointer = `/identifiers/${index}`;
          const update = (change: Partial<typeof identifier>) =>
            edit({ identifiers: draft.identifiers.map((other, at) => (at === index ? { ...other, ...change } : other)) });
          const countries = (COUNTRIES as readonly string[]).includes(identifier.country) ? COUNTRIES : [...COUNTRIES, identifier.country];
          return (
            <div key={index} className="subscription-row">
              <div className="subscription-field">
                <label>
                  {t('subscription.form.identifierType')}
                  <select aria-label={t('subscription.form.identifierTypeOf', { n })} value={identifier.type} onChange={(event) => update({ type: event.target.value as IdentifierType })} {...field.props(`${pointer}/type`)}>
                    {IDENTIFIER_TYPES.map((type) => (
                      <option key={type} value={type}>
                        {t(`subscription.identifierTypes.${type}`)}
                      </option>
                    ))}
                  </select>
                </label>
                {field.message(`${pointer}/type`)}
              </div>
              <div className="subscription-field">
                <label>
                  {t('subscription.form.country')}
                  <select aria-label={t('subscription.form.countryOf', { n })} value={identifier.country} onChange={(event) => update({ country: event.target.value })} {...field.props(`${pointer}/country`)}>
                    {countries.map((country) => (
                      <option key={country} value={country}>
                        {t(`subscription.form.countries.${country}`, { defaultValue: country })}
                      </option>
                    ))}
                  </select>
                </label>
                {field.message(`${pointer}/country`)}
              </div>
              <div className="subscription-field subscription-grow">
                <label>
                  {t('subscription.form.number')}
                  <input aria-label={t('subscription.form.numberOf', { n })} value={identifier.value} onChange={(event) => update({ value: event.target.value })} {...field.props(`${pointer}/value`)} />
                </label>
                {field.message(`${pointer}/value`)}
              </div>
              <div className="subscription-field">
                <label>
                  {t('subscription.form.validUntil')}
                  <input type="date" aria-label={t('subscription.form.validUntilOf', { n })} value={identifier.validUntil} onChange={(event) => update({ validUntil: event.target.value })} {...field.props(`${pointer}/validUntil`)} />
                </label>
                {field.message(`${pointer}/validUntil`)}
              </div>
              <Button variant="ghost" onClick={() => edit({ identifiers: draft.identifiers.filter((_, at) => at !== index) })}>
                {t('subscription.form.removeIdentifier', { n })}
              </Button>
              {field.message(pointer)}
            </div>
          );
        })}
        <Button variant="secondary" onClick={() => edit({ identifiers: [...draft.identifiers, emptyIdentifier(draft.kind)] })}>
          {t('subscription.form.addIdentifier')}
        </Button>
      </fieldset>

      <fieldset className="subscription-group">
        <legend>{t('subscription.form.address')}</legend>
        <div className="subscription-columns">
          <div className="subscription-field">
            <label>
              {t('subscription.form.division')}
              <input value={draft.divisionCode} placeholder="GN-C-KAL" onChange={(event) => edit({ divisionCode: event.target.value })} {...field.props('/address/divisionCode')} />
            </label>
            {field.message('/address/divisionCode')}
            <span className="subscription-hint">{t('subscription.form.divisionHint')}</span>
          </div>
          <div className="subscription-field">
            <label>
              {t('subscription.form.line')}
              <input value={draft.line} onChange={(event) => edit({ line: event.target.value })} {...field.props('/address/line')} />
            </label>
            {field.message('/address/line')}
          </div>
          <div className="subscription-field">
            <label>
              {t('subscription.form.latitude')}
              <input inputMode="decimal" value={draft.latitude} onChange={(event) => edit({ latitude: event.target.value })} {...field.props('/address/latitude')} />
            </label>
            {field.message('/address/latitude')}
          </div>
          <div className="subscription-field">
            <label>
              {t('subscription.form.longitude')}
              <input inputMode="decimal" value={draft.longitude} onChange={(event) => edit({ longitude: event.target.value })} {...field.props('/address/longitude')} />
            </label>
            {field.message('/address/longitude')}
          </div>
          <div className="subscription-field">
            <label>
              {t('subscription.form.plusCode')}
              <input value={draft.plusCode} onChange={(event) => edit({ plusCode: event.target.value })} {...field.props('/address/plusCode')} />
            </label>
            {field.message('/address/plusCode')}
          </div>
        </div>
        {field.message('/address')}
      </fieldset>

      <fieldset className="subscription-choices">
        <legend>{t('subscription.form.language')}</legend>
        {(['fr', 'en'] as const).map((language) => (
          <label key={language}>
            <input type="radio" name="language" value={language} checked={draft.language === language} onChange={() => edit({ language })} />{' '}
            {t(`subscription.party.languages.${language}`)}
          </label>
        ))}
        {field.message('/preferredLanguage')}
      </fieldset>

      <fieldset className="subscription-choices">
        <legend>{t('subscription.form.channel')}</legend>
        {(['WHATSAPP', 'SMS'] as const).map((channel) => (
          <label key={channel}>
            <input type="radio" name="channel" value={channel} checked={draft.channel === channel} onChange={() => edit({ channel })} />{' '}
            {t(`subscription.party.channels.${channel}`)}
          </label>
        ))}
        <p className="subscription-hint">{t('subscription.form.channelHint')}</p>
        {field.message('/preferredChannel')}
      </fieldset>

      {mode === 'create' ? (
        <fieldset className="subscription-group">
          <legend>{t('subscription.form.consents')}</legend>
          <p className="subscription-hint">{t('subscription.form.consentsHint')}</p>
          {CONSENT_PURPOSES.map((purpose: ConsentPurpose) => (
            <label key={purpose} className="subscription-check">
              <input
                type="checkbox"
                checked={consents[purpose]}
                onChange={(event) => {
                  setConsents((current) => ({ ...current, [purpose]: event.target.checked }));
                  onEdit?.();
                }}
                {...(purpose === 'DATA_PROCESSING' ? field.props('/consents') : {})}
              />{' '}
              {t(`subscription.form.consentLabels.${purpose}`)}
            </label>
          ))}
          {field.message('/consents')}
        </fieldset>
      ) : null}

      {errors.size > 0 ? (
        <div role="alert" className="subscription-error">
          <p>{t('subscription.form.fix')}</p>
          {others.length > 0 ? (
            <ul>
              {others.map(([pointer, message]) => (
                <li key={pointer}>{message}</li>
              ))}
            </ul>
          ) : null}
        </div>
      ) : null}
      {notice}
      <div className="subscription-actions">
        <Button type="submit" disabled={pending}>
          {t(mode === 'create' ? 'subscription.form.create' : 'subscription.form.save')}
        </Button>
        <Link to={cancelTo}>{t('subscription.form.cancel')}</Link>
      </div>
    </form>
  );
}

type CreateOutcome = { kind: 'duplicates'; candidates: PartySummary[] } | { kind: 'created'; result: PartyWithEtag };

/**
 * Création d'un client : la saisie est d'abord confrontée aux fiches existantes ; s'il y a des candidats,
 * l'alerte de doublon s'affiche et « Créer quand même » renvoie la création en les déclarant vus.
 */
export function CreatePartyPage() {
  const { t } = useTranslation();
  const api = useApi();
  const queryClient = useQueryClient();
  const navigate = useNavigate();
  const [errors, setErrors] = useState<Map<string, string>>(new Map());
  const [failure, setFailure] = useState<string>();
  const [duplicates, setDuplicates] = useState<{ candidates: PartySummary[]; draft: PartyDraft; consents: ConsentChoices }>();

  const create = useMutation({
    mutationFn: async ({ draft, consents, acknowledged }: { draft: PartyDraft; consents: ConsentChoices; acknowledged?: string[] }): Promise<CreateOutcome> => {
      const input = partyInput(draft);
      if (!acknowledged) {
        const found = await api.checkPartyDuplicates(input);
        if (found.items.length > 0) {
          return { kind: 'duplicates', candidates: found.items };
        }
      }
      const result = await api.createParty({ ...input, consents: consentsInput(consents), acknowledgedDuplicates: acknowledged ?? [] });
      return { kind: 'created', result };
    },
    onMutate: () => {
      setErrors(new Map());
      setFailure(undefined);
      setDuplicates(undefined);
    },
    onSuccess: (outcome, { draft, consents }) => {
      if (outcome.kind === 'duplicates') {
        setDuplicates({ candidates: outcome.candidates, draft, consents });
        return;
      }
      queryClient.setQueryData(['party', outcome.result.party.id], outcome.result);
      void navigate(`/clients/${outcome.result.party.id}`);
    },
    onError: (error, { draft }) => {
      const found = serverErrors(problemOf(error), draft);
      setErrors(found);
      if (found.size === 0) {
        setFailure(t('subscription.form.failed', { message: messageOf(error) }));
      }
    },
  });

  return (
    <>
      <PageHeader title={t('subscription.form.createTitle')} subtitle={t('subscription.form.createSubtitle')} />
      <PartyForm
        mode="create"
        initial={emptyDraft()}
        pending={create.isPending}
        errors={errors}
        cancelTo="/clients"
        onSubmit={(draft, consents) => create.mutate({ draft, consents })}
        onEdit={() => setDuplicates(undefined)}
        notice={
          <>
            {failure ? (
              <p role="alert" className="subscription-error">
                {failure}
              </p>
            ) : null}
            {duplicates ? (
              <DuplicateAlert
                candidates={duplicates.candidates}
                pending={create.isPending}
                onCreateAnyway={() =>
                  create.mutate({
                    draft: duplicates.draft,
                    consents: duplicates.consents,
                    acknowledged: duplicates.candidates.map((candidate) => candidate.id),
                  })
                }
              />
            ) : null}
          </>
        }
      />
    </>
  );
}

/**
 * Modification d'un client sous If-Match. La saisie part de la version relue à l'ouverture ; si la fiche a changé
 * entre-temps (412), l'agent la recharge pour repartir de la dernière version.
 */
export function EditPartyPage() {
  const { t } = useTranslation();
  const api = useApi();
  const queryClient = useQueryClient();
  const navigate = useNavigate();
  const { id = '' } = useParams();
  // Toujours relue à l'ouverture : la version en cache peut dater d'avant une modification faite ailleurs, et son
  // ETag ferait échouer l'enregistrement (412).
  const loaded = useQuery({ queryKey: ['party', id], queryFn: () => api.getParty(id), refetchOnMount: 'always' });
  const [base, setBase] = useState<PartyWithEtag>();
  const [errors, setErrors] = useState<Map<string, string>>(new Map());
  const [failure, setFailure] = useState<string>();
  const [stale, setStale] = useState(false);
  if (!base && loaded.data && loaded.isFetchedAfterMount) {
    setBase(loaded.data);
  }

  const save = useMutation({
    mutationFn: ({ draft, etag }: { draft: PartyDraft; etag: string }) => api.updateParty(id, partyInput(draft), etag),
    onMutate: () => {
      setErrors(new Map());
      setFailure(undefined);
      setStale(false);
    },
    onSuccess: (result) => {
      queryClient.setQueryData(['party', id], result);
      void navigate(`/clients/${id}`);
    },
    onError: (error, { draft }) => {
      const problem = problemOf(error);
      if (problem?.status === 412) {
        setStale(true);
        return;
      }
      const found = serverErrors(problem, draft);
      setErrors(found);
      if (found.size === 0) {
        setFailure(t('subscription.form.failed', { message: messageOf(error) }));
      }
    },
  });
  const reload = async () => {
    const fresh = await loaded.refetch();
    if (fresh.data) {
      setBase(fresh.data);
      setStale(false);
      setErrors(new Map());
    }
  };

  if (!base) {
    return loaded.isError ? (
      <p role="alert" className="subscription-error">
        {t('subscription.loadFailed', { message: messageOf(loaded.error) })}
      </p>
    ) : (
      <p role="status">{t('subscription.loading')}</p>
    );
  }
  return (
    <>
      <PageHeader title={t('subscription.form.editTitle', { name: base.party.displayName })} />
      <PartyForm
        key={base.etag}
        mode="edit"
        initial={draftFromParty(base.party)}
        pending={save.isPending}
        errors={errors}
        cancelTo={`/clients/${id}`}
        onSubmit={(draft) => save.mutate({ draft, etag: base.etag })}
        notice={
          <>
            {failure ? (
              <p role="alert" className="subscription-error">
                {failure}
              </p>
            ) : null}
            {stale ? (
              <div role="alert" className="subscription-error">
                <p>{t('subscription.form.stale')}</p>
                <Button variant="secondary" onClick={() => void reload()}>
                  {t('subscription.form.reload')}
                </Button>
              </div>
            ) : null}
          </>
        }
      />
    </>
  );
}
