import type { Problem } from '@skyrocket/api-client';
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

interface FieldProps {
  label: string;
  error?: string | undefined;
}

/** Champ et son message d'erreur, relié par aria-describedby. */
function useFieldIds(error: string | undefined) {
  const id = useId();
  const errorId = `${id}-error`;
  return {
    id,
    errorId,
    aria: error ? { 'aria-invalid': true as const, 'aria-describedby': errorId } : {},
    message: error ? (
      <p id={errorId} className="studio-field-error">
        {error}
      </p>
    ) : null,
  };
}

export function TextField({
  label,
  error,
  value,
  onChange,
  required,
  maxLength,
  inputMode,
  extra,
}: FieldProps & {
  value: string;
  onChange: (value: string) => void;
  required?: boolean;
  maxLength?: number;
  inputMode?: 'numeric' | 'decimal';
  extra?: ReactNode;
}) {
  const field = useFieldIds(error);
  return (
    <div className="studio-field">
      <label htmlFor={field.id}>{label}</label>
      <input
        id={field.id}
        type="text"
        value={value}
        required={required}
        maxLength={maxLength}
        inputMode={inputMode}
        onChange={(event) => onChange(event.target.value)}
        {...field.aria}
      />
      {extra}
      {field.message}
    </div>
  );
}

export function SelectField<V extends string>({
  label,
  error,
  value,
  options,
  onChange,
}: FieldProps & { value: V; options: readonly { value: V; label: string }[]; onChange: (value: V) => void }) {
  const field = useFieldIds(error);
  return (
    <div className="studio-field">
      <label htmlFor={field.id}>{label}</label>
      <select id={field.id} value={value} onChange={(event) => onChange(event.target.value as V)} {...field.aria}>
        {options.map((option) => (
          <option key={option.value} value={option.value}>
            {option.label}
          </option>
        ))}
      </select>
      {field.message}
    </div>
  );
}

export function CheckboxField({
  label,
  error,
  checked,
  onChange,
}: FieldProps & { checked: boolean; onChange: (checked: boolean) => void }) {
  const field = useFieldIds(error);
  return (
    <div className="studio-field studio-checkbox">
      <input
        id={field.id}
        type="checkbox"
        checked={checked}
        onChange={(event) => onChange(event.target.checked)}
        {...field.aria}
      />
      <label htmlFor={field.id}>{label}</label>
      {field.message}
    </div>
  );
}
