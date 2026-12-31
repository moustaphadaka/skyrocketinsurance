import type { Problem, ProductOffer, Quote, QuoteInput, QuotePlanComparison, QuoteWithEtag } from '@skyrocket/api-client';
import { Button, PageHeader, StatusBadge } from '@skyrocket/design-system';
import { displayOrder } from '@skyrocket/questionnaire';
import { useTranslation } from '@skyrocket/i18n/react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import type { TFunction } from 'i18next';
import { useId, useState, type FormEvent } from 'react';
import { Link, useNavigate, useParams, useSearchParams } from 'react-router';
import { useApi } from '../api';
import { AcceptancePanel, showsAcceptance } from './AcceptancePanel';
import { dateTime, day, messageOf, problemOf } from '../format';
import { Facts, Section } from '../sections';
import { DeclarationPanel } from './DeclarationPanel';
import { BindPanel } from './BindPanel';
import { DocumentsPanel } from './DocumentsPanel';
import { getDraft, newDraft, type OfflineDraft, resumeDraft, saveDraft } from '../offline/drafts';
import { isNetworkFailure, keptRead, NotKeptOfflineError } from '../offline/offline-cache';
import { useOffline } from '../offline/OfflineContext';
import { useQuoteOnBehalf } from '../onBehalf';
import { EvidencePanel } from './EvidencePanel';
import { PaymentPanel } from './PaymentPanel';
import { coverageName, planName, quoteIdOf, quoteTone, variableLabel } from './labels';
import { PlanComparison } from './PlanComparison';
import { PricePanel } from './PricePanel';
import { QuoteHistory, QuoteRevisions } from './QuoteHistory';
import { QuoteForm, useFieldErrors } from './QuoteForm';
import { ReferralDecision, ReferralNotice } from './ReferralDecision';
import { RulesPanel } from './RulesPanel';
import { showsTransfer, TransferPanel } from './TransferPanel';
import {
  draftForOffer,
  draftFromQuote,
  emptyDraft,
  isDirty,
  quoteInput,
  todayUtc,
  type LocalErrors,
  type QuoteDraft,
} from './quote-form-state';

/** Champs du formulaire sous lesquels une erreur de l'API s'affiche ; les autres vont dans l'alerte générale. */
const SHOWN = [/^\/productCode$/, /^\/plan$/, /^\/options$/, /^\/inputs\/[^/]+$/, /^\/answers\/[^/]+$/, /^\/effectiveDate$/];

/** Pointeur d'une erreur de l'API rapporté au champ qui l'affiche. */
function fieldPointer(pointer: string): string {
  if (/^\/options\/\d+$/.test(pointer)) {
    return '/options';
  }
  return pointer === '/versionNumber' ? '/productCode' : pointer;
}

/** Erreurs d'un problème 400 : celles des champs du formulaire, et les autres messages. */
/** Erreurs gardées avec un brouillon (pointeur → message, clé vide sans champ), relues comme un problème. */
function storedProblem(errors: Record<string, string>): Pick<Problem, 'errors'> {
  return {
    errors: Object.entries(errors).map(([pointer, message]) => ({ pointer, code: 'STORED', message })),
  };
}

function serverErrors(problem: Pick<Problem, 'errors'> | undefined): { fields: Map<string, string>; others: string[] } {
  const fields = new Map<string, string>();
  const others: string[] = [];
  for (const error of problem?.errors ?? []) {
    const pointer = fieldPointer(error.pointer);
    if (SHOWN.some((pattern) => pattern.test(pointer))) {
      const known = fields.get(pointer);
      fields.set(pointer, known ? `${known} ${error.message}` : error.message);
    } else {
      others.push(error.message);
    }
  }
  return { fields, others };
}

function translated(errors: LocalErrors, t: TFunction): Map<string, string> {
  return new Map(
    [...errors].map(([pointer, error]) => [pointer, typeof error === 'string' ? t(error) : t(error.key, error.params)]),
  );
}

/** Saisie refusée avant l'envoi (nombre illisible) : rien n'est envoyé. */
class LocalInputError extends Error {
  constructor(readonly errors: LocalErrors) {
    super('Saisie du devis invalide.');
  }
}

interface Notice {
  text: string;
  /** Proposer de relire le devis (412). */
  reload?: boolean;
}

function NoticeLine({ notice, onReload }: { notice: Notice | null; onReload: () => void }) {
  const { t } = useTranslation();
  if (!notice) {
    return null;
  }
  return (
    <div className="subscription-notice">
      <p role="alert" className="subscription-error">
        {notice.text}
      </p>
      {notice.reload ? (
        <Button variant="secondary" onClick={onReload}>
          {t('subscription.quote.reload')}
        </Button>
      ) : null}
    </div>
  );
}

/**
 * Nouveau devis pour le client de « ?client= » : produit en vente, saisie, puis enregistrement en brouillon. Avec
 * « &brouillon= », la saisie d'un brouillon gardé sur l'appareil est reprise.
 */
export function NewQuotePage() {
  const { t } = useTranslation();
  const [params] = useSearchParams();
  const resumedId = params.get('brouillon');
  const { vault } = useOffline();
  const resumed = useQuery({
    queryKey: ['offline-draft', resumedId],
    queryFn: async () => (vault && resumedId ? ((await getDraft(vault, resumedId)) ?? null) : null),
    enabled: resumedId !== null,
  });
  if (resumedId !== null && resumed.isLoading) {
    return <p role="status">{t('subscription.loading')}</p>;
  }
  return <NewQuoteForm key={resumedId ?? 'new'} resumed={resumed.data ?? undefined} />;
}

function NewQuoteForm({ resumed }: { resumed: OfflineDraft | undefined }) {
  const { t } = useTranslation();
  const api = useApi();
  const navigate = useNavigate();
  const queryClient = useQueryClient();
  const [params] = useSearchParams();
  const partyId = resumed?.partyId ?? params.get('client') ?? '';
  const { vault, offline } = useOffline();
  const party = useQuery({
    queryKey: ['party', partyId],
    queryFn: () => keptRead(vault, `party:${partyId}`, offline, () => api.getParty(partyId)),
    enabled: partyId !== '',
  });
  const catalog = useQuery({
    queryKey: ['catalog-products'],
    queryFn: () => keptRead(vault, 'catalog', offline, () => api.listCatalogProducts({ limit: 200 })),
  });
  const [draft, setDraft] = useState<QuoteDraft>(() => resumed?.draft ?? emptyDraft(todayUtc()));
  // Brouillon refusé par le serveur : ses erreurs s'affichent dès la reprise de la saisie.
  const [initial] = useState(() => (resumed?.status === 'INVALID' ? serverErrors(storedProblem(resumed.errors)) : undefined));
  const [errors, setErrors] = useState<ReadonlyMap<string, string>>(initial?.fields ?? new Map());
  const [notice, setNotice] = useState<string | null>(
    initial ? (initial.others.length > 0 ? initial.others.join(' ') : t('subscription.quote.fix')) : null,
  );
  const field = useFieldErrors(errors);

  const products = (catalog.data?.items ?? []).filter((product) => product.currentVersion?.status === 'PUBLISHED');
  const only = products.length === 1 ? products[0] : undefined;
  const selected = draft.productCode
    ? { code: draft.productCode, version: draft.versionNumber }
    : only?.currentVersion
      ? { code: only.code, version: only.currentVersion.number }
      : undefined;
  const offer = useQuery({
    queryKey: ['offer', selected?.code, selected?.version],
    queryFn: () =>
      keptRead(vault, `offer:${selected!.code}:${selected!.version}`, offline, () =>
        api.getProductOffer(selected!.code, selected!.version),
      ),
    enabled: selected !== undefined,
  });
  const shown = offer.data ? draftForOffer(draft, offer.data) : draft;

  /** Garde la saisie, déjà contrôlée, sur l'appareil : elle partira au retour du réseau. */
  const keep = async () => {
    if (!vault || !party.data || !offer.data) {
      setNotice(t('subscription.offline.cannotKeep'));
      return;
    }
    const fields = {
      partyId,
      partyName: party.data.party.displayName,
      productName: offer.data.productName,
      draft: shown,
      input: quoteInput(shown, partyId, offer.data).input,
    };
    const kept = resumed ? resumeDraft(resumed, fields) : newDraft(fields);
    await saveDraft(vault, kept);
    await queryClient.invalidateQueries({ queryKey: ['offline-draft'] });
    await queryClient.invalidateQueries({ queryKey: ['offline-drafts'] });
    navigate(`/brouillons/${kept.id}`);
  };

  const create = useMutation({
    mutationFn: (input: QuoteInput) => api.createQuote(input),
    onSuccess: (result) => {
      queryClient.setQueryData(['quote', result.quote.id], result);
      void queryClient.invalidateQueries({ queryKey: ['quotes'] });
      navigate(`/devis/${result.quote.id}`);
    },
    onError: (error) => {
      if (vault && isNetworkFailure(error)) {
        void keep();
        return;
      }
      const problem = problemOf(error);
      if (problem?.status === 400) {
        const { fields, others } = serverErrors(problem);
        setErrors(fields);
        setNotice(others.length > 0 ? others.join(' ') : t('subscription.quote.fix'));
      } else {
        setNotice(t('subscription.quote.failed', { message: messageOf(error) }));
      }
    },
  });

  const submit = (event: FormEvent) => {
    event.preventDefault();
    if (!offer.data) {
      return;
    }
    const { input, errors: local } = quoteInput(shown, partyId, offer.data);
    if (local.size > 0) {
      setErrors(translated(local, t));
      setNotice(t('subscription.quote.fix'));
      return;
    }
    setErrors(new Map());
    setNotice(null);
    // Un brouillon repris reste sur l'appareil : la synchronisation l'envoie avec ses pièces.
    if (offline || resumed) {
      void keep();
      return;
    }
    create.mutate(input);
  };

  if (partyId === '') {
    return (
      <>
        <PageHeader title={t('subscription.quote.newTitle')} />
        <p>{t('subscription.quote.noClient')}</p>
        <p>
          <Link to="/clients">{t('subscription.quote.findClient')}</Link>
        </p>
      </>
    );
  }

  const value = selected ? `${selected.code} ${selected.version}` : '';
  const productField = (
      <div className="subscription-field">
        <label>
          {t('subscription.quote.product')}
          <select
            value={value}
            onChange={(event) => {
              const [code = '', version = ''] = event.target.value.split(' ');
              setDraft({ ...shown, productCode: code, versionNumber: version });
            }}
            {...field.props('/productCode')}
          >
            {value === '' ? <option value="">{t('subscription.quote.chooseProduct')}</option> : null}
            {products.map((product) => (
              <option key={product.code} value={`${product.code} ${product.currentVersion?.number ?? ''}`}>
                {product.name} ({product.currentVersion?.number})
              </option>
            ))}
          </select>
        </label>
        {field.message('/productCode')}
      </div>
    );
  return (
    <>
      <p>
        <Link to={`/clients/${partyId}`}>{t('subscription.quote.backToClient')}</Link>
      </p>
      <PageHeader
        title={t('subscription.quote.newTitle')}
        {...(party.data ? { subtitle: t('subscription.quote.newSubtitle', { name: party.data.party.displayName }) } : {})}
      />
      {catalog.isLoading ? <p role="status">{t('subscription.loading')}</p> : null}
      {catalog.isError ? (
        <p role="alert" className="subscription-error">
          {catalog.error instanceof NotKeptOfflineError
            ? t('subscription.offline.notKept')
            : t('subscription.loadFailed', { message: messageOf(catalog.error) })}
        </p>
      ) : null}
      {catalog.data && products.length === 0 ? <p>{t('subscription.quote.noProduct')}</p> : null}
      {products.length > 0 ? (
        <form className="subscription-form" onSubmit={submit} noValidate>
          {offer.data ? (
            <QuoteForm
              offer={offer.data}
              draft={shown}
              errors={errors}
              onChange={(next) => {
                setDraft(next);
                setErrors(new Map());
              }}
              disabled={create.isPending}
              product={productField}
            />
          ) : (
            productField
          )}
          {offer.isLoading ? <p role="status">{t('subscription.loading')}</p> : null}
          {offer.isError ? (
            <p role="alert" className="subscription-error">
              {offer.error instanceof NotKeptOfflineError
                ? t('subscription.offline.notKept')
                : t('subscription.quote.offerUnavailable', { message: messageOf(offer.error) })}
            </p>
          ) : null}
          {notice ? (
            <p role="alert" className="subscription-error">
              {notice}
            </p>
          ) : null}
          <div className="subscription-actions">
            <Button type="submit" disabled={!offer.data || create.isPending}>
              {t('subscription.quote.actions.save')}
            </Button>
            <Link to={`/clients/${partyId}`}>{t('subscription.quote.cancelEdit')}</Link>
          </div>
        </form>
      ) : null}
    </>
  );
}

/** Saisie d'un devis qui ne se modifie plus : formule, options, réponses (ou variables) et date d'effet. */
function QuoteFacts({ quote, offer }: { quote: Quote; offer: ProductOffer | undefined }) {
  const { t, locale } = useTranslation();
  const questionnaire = offer?.questionnaire;
  const shown = (value: unknown): string | undefined => {
    if (value === undefined || value === null || value === '') {
      return undefined;
    }
    if (typeof value === 'boolean') {
      return t(value ? 'subscription.quote.yes' : 'subscription.quote.no');
    }
    return typeof value === 'number' ? new Intl.NumberFormat(locale).format(value) : String(value);
  };
  return (
    <Section title={t('subscription.quote.input')}>
      <Facts
        facts={[
          [t('subscription.quote.product'), `${quote.product.name} (${quote.product.version})`],
          [t('subscription.quote.plan'), planName(offer, quote.plan)],
          [
            t('subscription.quote.options'),
            quote.options.length > 0
              ? quote.options.map((option) => coverageName(offer, option)).join(', ')
              : t('subscription.quote.noOption'),
          ],
          ...(questionnaire
            ? displayOrder(questionnaire).map((question) => {
                const answer = quote.answers?.[question.code];
                const option = typeof answer === 'string'
                  ? question.options?.find((candidate) => candidate.value === answer)
                  : undefined;
                return [question.label, option ? option.label : shown(answer)] as [string, string | undefined];
              })
            : (offer ? offer.variables.map((variable) => variable.code) : Object.keys(quote.inputs ?? {})).map(
                (code) => [variableLabel(offer, code), shown(quote.inputs?.[code])] as [string, string | undefined],
              )),
          [t('subscription.quote.effectiveDate'), day(quote.effectiveDate, locale)],
        ]}
      />
    </Section>
  );
}

type Action =
  | 'save'
  | 'price'
  | 'compare'
  | 'issue'
  | 'revise'
  | 'cancel'
  | 'approveReferral'
  | 'rejectReferral'
  | 'finalCheck';

/** Action demandée ; le commentaire de l'arbitre accompagne un accord ou un refus de renvoi. */
interface ActionRequest {
  kind: Action;
  comment?: string | undefined;
}

/** Actions qui portent sur le devis tel qu'il est enregistré : la saisie modifiée n'est pas enregistrée avant. */
const AS_STORED: ReadonlySet<Action> = new Set(['cancel', 'approveReferral', 'rejectReferral', 'finalCheck']);

interface Outcome {
  saved: QuoteWithEtag;
  comparisons?: QuotePlanComparison[];
}

/**
 * Devis ouvert : saisie modifiable tant qu'il est en brouillon ou tarifé, sinon en lecture seule ; actions
 * annoncées par ses liens ; prix figé ; comparaison des formules. Une action sur une saisie modifiée
 * l'enregistre d'abord.
 */
function QuoteView({ quote, etag }: QuoteWithEtag) {
  const { t, locale } = useTranslation();
  const api = useApi();
  const navigate = useNavigate();
  const queryClient = useQueryClient();
  const offer = useQuery({
    queryKey: ['offer', quote.product.code, quote.product.version],
    queryFn: () => api.getProductOffer(quote.product.code, quote.product.version),
  });
  const links = quote._links;
  const editable = Boolean(links.update) && offer.data !== undefined;

  const [base, setBase] = useState(etag);
  const [draft, setDraft] = useState<QuoteDraft>(() => draftFromQuote(quote));
  if (base !== etag) {
    setBase(etag);
    setDraft(draftFromQuote(quote));
  }
  const shown = offer.data ? draftForOffer(draft, offer.data) : draft;
  const dirty = editable && offer.data ? isDirty(shown, quote, offer.data) : false;
  const [errors, setErrors] = useState<ReadonlyMap<string, string>>(new Map());
  const [notice, setNotice] = useState<Notice | null>(null);
  const [comparison, setComparison] = useState<{ etag: string; items: QuotePlanComparison[] } | null>(null);
  const [confirming, setConfirming] = useState(false);
  const key = ['quote', quote.id];
  const formId = useId();
  const saveOnBehalf = useQuoteOnBehalf(quote.id);

  const action = useMutation({
    mutationFn: async ({ kind, comment }: ActionRequest): Promise<Outcome> => {
      let current: QuoteWithEtag = { quote, etag };
      if (dirty && offer.data && !AS_STORED.has(kind)) {
        const { input, errors: local } = quoteInput(shown, quote.party.id, offer.data);
        if (local.size > 0) {
          throw new LocalInputError(local);
        }
        current = await api.updateQuote(quote.id, input, etag);
        queryClient.setQueryData(key, current);
      }
      switch (kind) {
        case 'save':
          return { saved: current };
        case 'price':
          return { saved: await api.priceQuote(quote.id, current.etag) };
        case 'compare':
          return { saved: current, comparisons: (await api.compareQuotePlans(quote.id)).items };
        case 'issue':
          return { saved: await api.issueQuote(quote.id, current.etag) };
        case 'revise':
          return { saved: await api.createQuoteRevision(quote.id, current.etag) };
        case 'cancel':
          return { saved: await api.cancelQuote(quote.id, current.etag) };
        case 'approveReferral':
          return { saved: await api.approveQuoteReferral(quote.id, current.etag, comment) };
        case 'rejectReferral':
          return { saved: await api.rejectQuoteReferral(quote.id, current.etag, comment ?? '') };
        case 'finalCheck':
          return { saved: await api.completeQuoteFinalCheck(quote.id, current.etag) };
      }
    },
    onMutate: () => {
      setNotice(null);
      setErrors(new Map());
    },
    onSuccess: (outcome, { kind }) => {
      queryClient.setQueryData(['quote', outcome.saved.quote.id], outcome.saved);
      void queryClient.invalidateQueries({ queryKey: ['quotes'] });
      setConfirming(false);
      if (kind === 'revise') {
        navigate(`/devis/${outcome.saved.quote.id}`);
        return;
      }
      if (outcome.comparisons) {
        setComparison({ etag: outcome.saved.etag, items: outcome.comparisons });
      }
    },
    onError: (error) => {
      setConfirming(false);
      if (error instanceof LocalInputError) {
        setErrors(translated(error.errors, t));
        setNotice({ text: t('subscription.quote.fix') });
        return;
      }
      const problem = problemOf(error);
      if (problem?.status === 412) {
        setNotice({ text: t('subscription.quote.stale'), reload: true });
        return;
      }
      void queryClient.invalidateQueries({ queryKey: key });
      void queryClient.invalidateQueries({ queryKey: ['quotes'] });
      if (problem?.code === 'QUOTE_PRICE_CHANGED') {
        setNotice({ text: t('subscription.quote.priceChanged') });
      } else if (problem?.status === 400) {
        const { fields, others } = serverErrors(problem);
        setErrors(fields);
        setNotice({ text: others.length > 0 ? others.join(' ') : t('subscription.quote.fix') });
      } else {
        setNotice({ text: t('subscription.quote.failed', { message: messageOf(error) }) });
      }
    },
  });
  const run = (kind: Action, comment?: string) => action.mutate({ kind, comment });
  const pending = action.isPending;

  const reload = async () => {
    setNotice(null);
    setErrors(new Map());
    await queryClient.refetchQueries({ queryKey: key });
    const fresh = queryClient.getQueryData<QuoteWithEtag>(key);
    if (fresh) {
      setDraft(draftFromQuote(fresh.quote));
    }
  };

  const status = quote.status;
  const audit =
    quote.issuedAt && quote.issuedBy
      ? t('subscription.quote.issuedBy', { date: dateTime(quote.issuedAt, locale), user: quote.issuedBy })
      : t('subscription.quote.createdBy', { date: dateTime(quote.createdAt, locale), user: quote.createdBy });

  const actions = (
    <div className="subscription-actions">
      {links.update ? (
        <Button type="submit" form={formId} variant="secondary" disabled={!dirty || pending}>
          {t('subscription.quote.actions.save')}
        </Button>
      ) : null}
      {links.price ? (
        <Button variant={links.issue ? 'secondary' : 'primary'} disabled={pending} onClick={() => run('price')}>
          {t('subscription.quote.actions.price')}
        </Button>
      ) : null}
      {links.compare ? (
        <Button variant="secondary" disabled={pending} onClick={() => run('compare')}>
          {t('subscription.quote.actions.compare')}
        </Button>
      ) : null}
      {links.issue ? (
        <Button disabled={pending} onClick={() => run('issue')}>
          {t('subscription.quote.actions.issue')}
        </Button>
      ) : null}
      {links.finalCheck ? (
        <Button disabled={pending} onClick={() => run('finalCheck')}>
          {t('subscription.quote.actions.finalCheck')}
        </Button>
      ) : null}
      {links.revise ? (
        <Button disabled={pending} onClick={() => run('revise')}>
          {t('subscription.quote.actions.revise')}
        </Button>
      ) : null}
      {links.cancel && !confirming ? (
        <Button variant="ghost" disabled={pending} onClick={() => setConfirming(true)}>
          {t('subscription.quote.actions.cancel')}
        </Button>
      ) : null}
      {confirming ? (
        <span className="subscription-confirm">
          {t('subscription.quote.cancelPrompt')}{' '}
          <Button variant="secondary" disabled={pending} onClick={() => run('cancel')}>
            {t('subscription.quote.actions.confirmCancel')}
          </Button>{' '}
          <Button variant="ghost" onClick={() => setConfirming(false)}>
            {t('subscription.quote.actions.keep')}
          </Button>
        </span>
      ) : null}
    </div>
  );

  return (
    <>
      <p>
        <Link to={`/clients/${quote.party.id}`}>{t('subscription.quote.backToClient')}</Link>
      </p>
      <PageHeader
        title={t('subscription.quote.title', { reference: quote.reference })}
        subtitle={`${quote.party.displayName} · ${quote.product.name} (${quote.product.version})`}
      />
      <p className="subscription-quote-status">
        <StatusBadge tone={quoteTone(status)}>{t(`subscription.quote.statuses.${status}`)}</StatusBadge>{' '}
        {quote.validUntil ? (
          <span>
            {t(status === 'EXPIRED' ? 'subscription.quote.expiredOn' : 'subscription.quote.validUntil', {
              date: day(quote.validUntil, locale),
            })}
          </span>
        ) : null}{' '}
        <span className="subscription-hint">{audit}</span>
        {quote.capturedOfflineAt ? (
          <>
            {' '}
            <span className="subscription-hint">
              {t('subscription.quote.capturedOfflineAt', { date: dateTime(quote.capturedOfflineAt, locale) })}
            </span>
          </>
        ) : null}
      </p>
      <ReferralNotice quote={quote} />
      {quote.policy ? (
        <p className="subscription-accepted">
          {t('subscription.quote.bound', {
            number: quote.policy.number,
            date: dateTime(quote.policy.boundAt, locale),
            user: quote.policy.boundBy,
          })}{' '}
          <Link to={`/contrats/${quote.policy.id}`}>
            {t('subscription.quote.openPolicy', { number: quote.policy.number })}
          </Link>
        </p>
      ) : null}
      {links.supersededBy ? (
        <p>
          {t('subscription.quote.superseded')}{' '}
          <Link to={`/devis/${quoteIdOf(links.supersededBy.href)}`}>{t('subscription.quote.openNext')}</Link>
        </p>
      ) : null}
      {links.update && offer.isError ? (
        <p role="alert" className="subscription-error">
          {t('subscription.quote.offerUnavailable', { message: messageOf(offer.error) })}
        </p>
      ) : null}
      {links.update && offer.isLoading ? <p role="status">{t('subscription.loading')}</p> : null}

      {editable && offer.data ? (
        <form
          id={formId}
          className="subscription-form"
          noValidate
          onSubmit={(event) => {
            event.preventDefault();
            run('save');
          }}
        >
          <QuoteForm
            offer={offer.data}
            draft={shown}
            errors={errors}
            onChange={(next) => {
              setDraft(next);
              setErrors(new Map());
            }}
            disabled={pending}
          />
        </form>
      ) : links.update && !offer.isError ? null : (
        <QuoteFacts quote={quote} offer={offer.data} />
      )}
      <NoticeLine notice={notice} onReload={() => void reload()} />
      {actions}
      {links.approveReferral || links.rejectReferral || links.approveReferralOnBehalf || links.rejectReferralOnBehalf ? (
        <ReferralDecision
          pending={pending}
          dirty={dirty}
          links={links}
          onApprove={(comment) => run('approveReferral', comment)}
          onReject={(reason) => run('rejectReferral', reason)}
          onBehalf={(verdict, comment, onBehalf) =>
            saveOnBehalf(() =>
              verdict === 'approve'
                ? api.approveQuoteReferral(quote.id, etag, comment, onBehalf)
                : api.rejectQuoteReferral(quote.id, etag, comment ?? '', onBehalf),
            )
          }
          onReload={() => void reload()}
        />
      ) : null}
      {showsAcceptance(quote) ? <AcceptancePanel quote={quote} etag={etag} /> : null}
      {showsTransfer(quote) ? <TransferPanel quote={quote} etag={etag} /> : null}
      <DocumentsPanel quote={quote} />
      {quote.status === 'READY_TO_BIND' ? <BindPanel quote={quote} etag={etag} /> : null}
      {quote.status === 'READY_TO_BIND' ? <PaymentPanel quoteId={quote.id} /> : null}

      {comparison && comparison.etag === etag ? (
        <PlanComparison
          items={comparison.items}
          currentPlan={quote.plan}
          onChoose={editable ? (plan) => setDraft({ ...shown, plan }) : undefined}
        />
      ) : null}
      <RulesPanel rules={quote.rules} />
      {quote.price ? <PricePanel price={quote.price} offer={offer.data} /> : null}
      {quote.declaration ? <DeclarationPanel declaration={quote.declaration} /> : null}
      {links.evidence ? <EvidencePanel quoteId={quote.id} /> : null}
      <div className="subscription-grid">
        <QuoteHistory quoteId={quote.id} />
        <QuoteRevisions quoteId={quote.id} />
      </div>
    </>
  );
}

/** Devis lu par son identifiant ; la vue repart de zéro d'un devis (ou d'une révision) à l'autre. */
export function QuotePage() {
  const { t } = useTranslation();
  const api = useApi();
  const { id = '' } = useParams();
  const loaded = useQuery({ queryKey: ['quote', id], queryFn: () => api.getQuote(id) });

  if (loaded.isLoading) {
    return <p role="status">{t('subscription.loading')}</p>;
  }
  if (loaded.isError || !loaded.data) {
    return (
      <p role="alert" className="subscription-error">
        {t('subscription.loadFailed', { message: messageOf(loaded.error) })}
      </p>
    );
  }
  return <QuoteView key={id} quote={loaded.data.quote} etag={loaded.data.etag} />;
}
