import { useId, type ReactNode } from 'react';

/** Bloc d'une page, nommé par son titre (région accessible). */
export function Section({ title, children }: { title: string; children: ReactNode }) {
  const id = useId();
  return (
    <section className="subscription-section" aria-labelledby={id}>
      <h2 id={id}>{title}</h2>
      {children}
    </section>
  );
}

/** Liste de définitions sans les valeurs absentes. */
export function Facts({ facts }: { facts: readonly [string, ReactNode | undefined][] }) {
  return (
    <dl className="subscription-facts">
      {facts
        .filter(([, value]) => value !== undefined && value !== null && value !== '')
        .map(([label, value]) => (
          <div key={label}>
            <dt>{label}</dt>
            <dd>{value}</dd>
          </div>
        ))}
    </dl>
  );
}
