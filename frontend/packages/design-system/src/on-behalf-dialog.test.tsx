import { commonResources, createI18n } from '@skyrocket/i18n';
import { I18nProvider } from '@skyrocket/i18n/react';
import { render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import type { ReactNode } from 'react';
import { describe, expect, it, vi } from 'vitest';
import { OnBehalfDialog } from './index';

const REASON = 'Client sans téléphone, accord en agence';

function renderDialog(props: Partial<Parameters<typeof OnBehalfDialog>[0]> = {}) {
  const onConfirm = props.onConfirm ?? vi.fn(async () => undefined);
  const onClose = props.onClose ?? vi.fn();
  const wrap = (node: ReactNode) => <I18nProvider i18n={createI18n('fr', commonResources)}>{node}</I18nProvider>;
  render(
    wrap(
      <OnBehalfDialog
        title="Accepter au nom du client"
        actingFor="Client"
        onConfirm={onConfirm}
        onClose={onClose}
        codePageHref={props.codePageHref}
      />,
    ),
  );
  return { onConfirm, onClose };
}

async function fill(reason: string, code: string) {
  await userEvent.type(screen.getByLabelText('Motif du recours'), reason);
  await userEvent.type(screen.getByLabelText('Votre code de validation'), code);
  await userEvent.click(screen.getByRole('button', { name: 'Valider au nom de' }));
}

describe('OnBehalfDialog', () => {
  it('confirme_avec_le_motif_et_le_code', async () => {
    const { onConfirm } = renderDialog();

    const dialog = screen.getByRole('dialog', { name: 'Accepter au nom du client' });
    expect(screen.getByLabelText('Motif du recours')).toHaveFocus();
    const code = screen.getByLabelText('Votre code de validation');
    expect(code).toHaveAttribute('type', 'password');
    expect(code).toHaveAttribute('inputmode', 'numeric');
    expect(code).toHaveAttribute('autocomplete', 'off');
    await fill(`  ${REASON}  `, '48213907');

    expect(dialog).toBeInTheDocument();
    expect(onConfirm).toHaveBeenCalledExactlyOnceWith({ reason: REASON, code: '48213907' });
  });

  it('refuse_un_motif_trop_court_sans_appeler_le_serveur', async () => {
    const { onConfirm } = renderDialog();

    await fill('Absent', '48213907');

    expect(onConfirm).not.toHaveBeenCalled();
    expect(screen.getByText('Le motif doit compter de 10 à 500 caractères.')).toBeInTheDocument();
    expect(screen.getByLabelText('Motif du recours')).toHaveAttribute('aria-invalid', 'true');
  });

  it('affiche_les_essais_restants_sous_le_code_et_vide_le_champ', async () => {
    const onConfirm = vi.fn(async () => {
      throw Object.assign(new Error('Code incorrect'), {
        problem: {
          title: 'Code incorrect',
          code: 'INVALID_CODE',
          errors: [{ pointer: '/onBehalf/code', detail: 'Code incorrect : encore 3 essais.' }],
        },
      });
    });
    renderDialog({ onConfirm });

    await fill(REASON, '11111111');

    expect(await screen.findByText('Code incorrect : encore 3 essais.')).toBeInTheDocument();
    expect(screen.getByLabelText('Votre code de validation')).toHaveValue('');
    expect(screen.getByLabelText('Votre code de validation')).toHaveAttribute('aria-invalid', 'true');
    expect(screen.getByLabelText('Motif du recours')).toHaveValue(REASON);
  });

  it('lit_le_message_des_erreurs_de_champ_du_contrat', async () => {
    const onConfirm = vi.fn(async () => {
      throw Object.assign(new Error('Requête invalide'), {
        problem: {
          title: 'Requête invalide',
          code: 'VALIDATION_FAILED',
          errors: [
            { pointer: '/onBehalf/reason', code: 'TOO_SHORT', message: 'Motif trop court pour le serveur.' },
            { pointer: '/onBehalf/code', code: 'INVALID_CODE', message: 'Code incorrect : encore 2 essais.' },
          ],
        },
      });
    });
    renderDialog({ onConfirm });

    await fill(REASON, '11111111');

    expect(await screen.findByText('Code incorrect : encore 2 essais.')).toBeInTheDocument();
    expect(screen.getByText('Motif trop court pour le serveur.')).toBeInTheDocument();
  });

  it('affiche_le_blocage_du_code', async () => {
    const onConfirm = vi.fn(async () => {
      throw Object.assign(new Error('Bloqué'), {
        problem: { code: 'ADMIN_CODE_LOCKED', detail: 'Code de validation bloqué jusqu’à 09:30.' },
      });
    });
    renderDialog({ onConfirm });

    await fill(REASON, '11111111');

    expect(await screen.findByRole('alert')).toHaveTextContent('Code de validation bloqué jusqu’à 09:30.');
    expect(screen.getByLabelText('Votre code de validation')).toHaveValue('');
  });

  it('propose_de_definir_son_code_quand_il_manque', async () => {
    const onConfirm = vi.fn(async () => {
      throw Object.assign(new Error('Pas de code'), {
        problem: { code: 'ADMIN_CODE_NOT_SET', detail: 'Définissez d’abord votre code de validation.' },
      });
    });
    renderDialog({ onConfirm, codePageHref: '/administration/code-de-validation' });

    await fill(REASON, '48213907');

    expect(await screen.findByRole('alert')).toHaveTextContent('Définissez d’abord votre code de validation.');
    expect(screen.getByRole('link', { name: 'Définir mon code' })).toHaveAttribute(
      'href',
      '/administration/code-de-validation',
    );
  });

  it('rappelle_au_nom_de_qui_on_agit', () => {
    const wrap = (node: ReactNode) => <I18nProvider i18n={createI18n('fr', commonResources)}>{node}</I18nProvider>;
    render(
      wrap(
        <OnBehalfDialog title="Viser au nom de la DJ" actingFor="Direction juridique" onConfirm={vi.fn()} onClose={vi.fn()} />,
      ),
    );

    expect(screen.getByText('Vous agissez au nom de : Direction juridique')).toBeInTheDocument();
  });

  it('se_ferme_par_echap_ou_annuler', async () => {
    const { onClose } = renderDialog();

    await userEvent.keyboard('{Escape}');
    await userEvent.click(screen.getByRole('button', { name: 'Annuler' }));

    expect(onClose).toHaveBeenCalledTimes(2);
  });
});
