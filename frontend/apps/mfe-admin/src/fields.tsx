import { ApiProblemError, type Problem } from '@skyrocket/api-client';
import { useId, type ReactNode } from 'react';

/** Messages d'erreur d'un problème, rangés par pointeur JSON (RFC 6901). */
export function fieldErrors(problem: Problem | undefined): Map<string, string> {
  const errors = new Map<string, string>();
  for (const error of problem?.errors ?? []) {
    const known = errors.get(error.pointer);
    errors.set(error.pointer, known ? `${known} ${error.message}` : error.message);
  }
  return errors;
}

/** Problème RFC 9457 d'une erreur d'appel, s'il y en a un. */
export function problemOf(error: unknown): Problem | undefined {
  return error instanceof ApiProblemError ? error.problem : undefined;
}

interface FieldProps {
  label: string;
  error?: string | undefined;
  /** Explication sous le champ, toujours visible. */
  hint?: string | undefined;
}

function useField(error: string | undefined, hint: string | undefined) {
  const id = useId();
  const described = [hint ? `${id}-hint` : null, error ? `${id}-error` : null].filter(Boolean).join(' ');
  return {
    id,
    aria: {
      ...(error ? { 'aria-invalid': true as const } : {}),
      ...(described ? { 'aria-describedby': described } : {}),
    },
    after: (
      <>
        {hint ? (
          <p id={`${id}-hint`} className="admin-hint">
            {hint}
          </p>
        ) : null}
        {error ? (
          <p id={`${id}-error`} className="admin-field-error">
            {error}
          </p>
        ) : null}
      </>
    ),
  };
}

export function TextField({
  label,
  error,
  hint,
  value,
  onChange,
  required,
  maxLength,
  type = 'text',
  disabled,
  inputMode,
  autoComplete,
}: FieldProps & {
  value: string;
  onChange: (value: string) => void;
  required?: boolean;
  maxLength?: number;
  type?: 'text' | 'email' | 'date' | 'password';
  disabled?: boolean;
  inputMode?: 'decimal' | 'numeric';
  autoComplete?: string;
}) {
  const field = useField(error, hint);
  return (
    <div className="admin-field">
      <label htmlFor={field.id}>{label}</label>
      <input
        id={field.id}
        type={type}
        value={value}
        required={required}
        maxLength={maxLength}
        disabled={disabled}
        inputMode={inputMode}
        autoComplete={autoComplete}
        onChange={(event) => onChange(event.target.value)}
        {...field.aria}
      />
      {field.after}
    </div>
  );
}

export function TextAreaField({
  label,
  error,
  hint,
  value,
  onChange,
  maxLength,
}: FieldProps & { value: string; onChange: (value: string) => void; maxLength?: number }) {
  const field = useField(error, hint);
  return (
    <div className="admin-field">
      <label htmlFor={field.id}>{label}</label>
      <textarea
        id={field.id}
        value={value}
        maxLength={maxLength}
        rows={3}
        onChange={(event) => onChange(event.target.value)}
        {...field.aria}
      />
      {field.after}
    </div>
  );
}

export function SelectField({
  label,
  error,
  hint,
  value,
  options,
  onChange,
  required,
}: FieldProps & {
  value: string;
  options: readonly { value: string; label: string }[];
  onChange: (value: string) => void;
  required?: boolean;
}) {
  const field = useField(error, hint);
  return (
    <div className="admin-field">
      <label htmlFor={field.id}>{label}</label>
      <select id={field.id} value={value} required={required} onChange={(event) => onChange(event.target.value)} {...field.aria}>
        {options.map((option) => (
          <option key={option.value} value={option.value}>
            {option.label}
          </option>
        ))}
      </select>
      {field.after}
    </div>
  );
}

export function CheckboxField({
  label,
  checked,
  onChange,
  disabled,
  hint,
  error,
}: FieldProps & { checked: boolean; onChange: (checked: boolean) => void; disabled?: boolean }) {
  const field = useField(error, hint);
  return (
    <div className="admin-checkbox">
      <input
        id={field.id}
        type="checkbox"
        checked={checked}
        disabled={disabled}
        onChange={(event) => onChange(event.target.checked)}
        {...field.aria}
      />
      <label htmlFor={field.id}>{label}</label>
      {field.after}
    </div>
  );
}

/** Erreurs de l'API qui ne se rattachent à aucun champ affiché, et message du problème. */
export function ProblemAlert({
  problem,
  shown,
  title,
}: {
  problem: Problem | undefined;
  shown: ReadonlySet<string>;
  title: ReactNode;
}) {
  if (!problem) {
    return null;
  }
  const unplaced = (problem.errors ?? []).filter((error) => !shown.has(error.pointer));
  return (
    <div role="alert" className="admin-alert">
      <p>{problem.detail ?? title}</p>
      {unplaced.length > 0 ? (
        <ul>
          {unplaced.map((error) => (
            <li key={`${error.pointer}-${error.code}`}>{error.message}</li>
          ))}
        </ul>
      ) : null}
    </div>
  );
}
