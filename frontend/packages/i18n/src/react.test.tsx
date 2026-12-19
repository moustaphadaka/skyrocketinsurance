import { render, screen } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import { createI18n } from './index';
import { I18nProvider, useTranslation } from './react';

function Greeting({ name }: { name: string }) {
  const { t, locale } = useTranslation();
  return (
    <p lang={locale}>
      {t('demo.hello', { name })}
    </p>
  );
}

const resources = { fr: { demo: { hello: 'Bonjour {{name}}' } }, en: { demo: { hello: 'Hello {{name}}' } } };

describe('I18nProvider', () => {
  it('fournit la traduction de la langue de l’instance', () => {
    render(
      <I18nProvider i18n={createI18n('en', resources)}>
        <Greeting name="Aïssatou" />
      </I18nProvider>,
    );
    expect(screen.getByText('Hello Aïssatou')).toHaveAttribute('lang', 'en');
  });

  it('exige un fournisseur', () => {
    expect(() => render(<Greeting name="x" />)).toThrow(/I18nProvider/);
  });
});
