import {
  ApiProblemError,
  newIdempotencyKey,
  requiredFilled,
  templateBody,
  type HalFormsProperty,
  type HalFormsTemplate,
  type VersionWithEtag,
} from '@skyrocket/api-client';
import { Button, OnBehalfDialog, type OnBehalf } from '@skyrocket/design-system';
import { useTranslation } from '@skyrocket/i18n/react';
import { useMutation } from '@tanstack/react-query';
import { useEffect, useId, useMemo, useRef, useState, type FormEvent } from 'react';
import { useApi } from '../api';

/** Page de l'administration où l'administrateur définit son code de validation. */
const CODE_PAGE = '/administration/code-de-validation';

/** Champ du gabarit qui porte la demande « au nom de » : il est saisi dans la fenêtre partagée, pas ici. */
const ON_BEHALF_FIELD = 'onBehalf';

/** Rôle remplacé par le recours, d'après l'action du circuit (LifecyclePolicy côté serveur). */
const REPLACED_ROLE: Record<string, string> = {
  requestLegalChanges: 'LEGAL_REVIEWER',
  approveLegal: 'LEGAL_REVIEWER',
  reject: 'LEGAL_REVIEWER',
  approveCarrier: 'RISK_CARRIER',
  requestCarrierChanges: 'RISK_CARRIER',
  publish: 'TENANT_ADMIN',
};

interface ActionDialogProps {
  /** Nom du gabarit (approveLegal, approveLegalOnBehalf…). */
  name?: string | undefined;
  template: HalFormsTemplate;
  /** ETag de la version affichée, envoyé en If-Match. */
  etag: string;
  onDone: (result: VersionWithEtag) => void;
  /** La version a changé depuis sa lecture (412) : la page propose de la recharger. */
  onStale: () => void;
  onClose: () => void;
}

/** Champ généré depuis une propriété du gabarit : zone de texte, date, ou texte court. */
function Field({
  property,
  value,
  onChange,
  autoFocus,
}: {
  property: HalFormsProperty;
  value: string;
  onChange: (value: string) => void;
  autoFocus: boolean;
}) {
  const { t } = useTranslation();
  const id = useId();
  const label = t(`studio.dialog.fields.${property.name}`, { defaultValue: property.name });
  const common = {
    id,
    name: property.name,
    value,
    required: property.required,
    autoFocus,
    onChange: (event: { target: { value: string } }) => onChange(event.target.value),
  };
  return (
    <div className="studio-field">
      <label htmlFor={id}>
        {label}
        {property.required ? <span className="studio-required"> ({t('studio.dialog.required')})</span> : null}
      </label>
      {property.type === 'textarea' ? (
        <textarea {...common} rows={4} maxLength={property.maxLength} />
      ) : (
        <input {...common} type={property.type === 'date' ? 'date' : 'text'} maxLength={property.maxLength} />
      )}
    </div>
  );
}

/**
 * Boîte de dialogue d'une action, générée depuis les propriétés de son gabarit. La clé d'idempotence
 * naît à l'ouverture et sert à chaque nouvel envoi du même contenu ; une saisie modifiée est une
 * nouvelle intention et reçoit une nouvelle clé (le serveur refuserait une clé réutilisée pour un
 * autre corps).
 */
export function ActionDialog({ name, template, etag, onDone, onStale, onClose }: ActionDialogProps) {
  const { t } = useTranslation();
  const api = useApi();
  const titleId = useId();
  const [values, setValues] = useState<Record<string, string>>({});
  const [idempotencyKey, setIdempotencyKey] = useState(newIdempotencyKey);
  const dialog = useRef<HTMLDivElement>(null);
  const onBehalf = template.properties.some((property) => property.name === ON_BEHALF_FIELD);
  /** Champs saisis ici : ceux du gabarit, sans la demande « au nom de ». */
  const fields = useMemo(
    () => ({ ...template, properties: template.properties.filter((property) => property.name !== ON_BEHALF_FIELD) }),
    [template],
  );
  const [confirming, setConfirming] = useState(false);
  /** Clé d'idempotence du recours : la même tant que le motif ne change pas (le code n'entre pas dans l'empreinte). */
  const attempt = useRef<{ reason: string; key: string } | null>(null);
  const submit = useMutation({
    mutationFn: () => api.submitTemplate(template, templateBody(template, values), { etag, idempotencyKey }),
    onSuccess: onDone,
    onError: (error) => {
      if (error instanceof ApiProblemError && error.status === 412) {
        onStale();
      }
    },
  });

  useEffect(() => {
    if (fields.properties.length === 0) {
      dialog.current?.focus();
    }
  }, [fields]);

  function change(name: string, value: string) {
    setValues((current) => ({ ...current, [name]: value }));
    setIdempotencyKey(newIdempotencyKey());
  }

  function send(event: FormEvent) {
    event.preventDefault();
    if (onBehalf) {
      setConfirming(true);
      return;
    }
    submit.mutate();
  }

  async function confirmOnBehalf(request: OnBehalf) {
    if (attempt.current?.reason !== request.reason) {
      attempt.current = { reason: request.reason, key: newIdempotencyKey() };
    }
    try {
      onDone(
        await api.submitTemplate(
          template,
          { ...templateBody(fields, values), onBehalf: request },
          { etag, idempotencyKey: attempt.current.key },
        ),
      );
    } catch (error) {
      if (error instanceof ApiProblemError && error.status === 412) {
        onStale();
      }
      throw error;
    }
  }

  if (onBehalf && (confirming || fields.properties.length === 0)) {
    const role = REPLACED_ROLE[(name ?? '').replace(/OnBehalf$/, '')];
    return (
      <OnBehalfDialog
        title={template.title.replace(/…$/, '')}
        actingFor={t(`studio.onBehalf.who.${role ?? 'unknown'}`)}
        onConfirm={confirmOnBehalf}
        onClose={onClose}
        codePageHref={CODE_PAGE}
      />
    );
  }

  const problem = submit.error instanceof ApiProblemError ? submit.error.problem : undefined;
  return (
    <div className="studio-dialog-backdrop">
      <div
        ref={dialog}
        role="dialog"
        aria-modal="true"
        aria-labelledby={titleId}
        tabIndex={-1}
        className="studio-dialog"
        onKeyDown={(event) => {
          if (event.key === 'Escape') {
            onClose();
          }
        }}
      >
        <h2 id={titleId}>{template.title}</h2>
        <form onSubmit={send}>
          {fields.properties.map((property, index) => (
            <Field
              key={property.name}
              property={property}
              value={values[property.name] ?? ''}
              onChange={(value) => change(property.name, value)}
              autoFocus={index === 0}
            />
          ))}
          {submit.isError && !(problem?.status === 412) ? (
            <div role="alert" className="sr-remote-error">
              {problem ? (
                <>
                  <strong>{problem.title}</strong>
                  {problem.detail ? <p>{problem.detail}</p> : null}
                  {problem.errors?.length ? (
                    <ul>
                      {problem.errors.map((error) => (
                        <li key={`${error.pointer} ${error.code}`}>{error.message}</li>
                      ))}
                    </ul>
                  ) : null}
                </>
              ) : (
                <p>{t('studio.dialog.networkError')}</p>
              )}
            </div>
          ) : null}
          <div className="studio-dialog-buttons">
            <Button variant="ghost" onClick={onClose}>
              {t('studio.dialog.cancel')}
            </Button>
            <Button type="submit" disabled={!requiredFilled(fields, values) || submit.isPending}>
              {t(onBehalf ? 'studio.dialog.continue' : 'studio.dialog.send')}
            </Button>
          </div>
        </form>
      </div>
    </div>
  );
}
