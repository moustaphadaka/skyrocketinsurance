import { render, screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { useState } from 'react';
import { describe, expect, it } from 'vitest';
import { emptyValues } from './logic';
import type { AnswerValue, QuestionnaireModel } from './model';
import { QuestionnaireForm } from './QuestionnaireForm';
import { Providers, sampleModel } from './test-support';

function Harness({ model = sampleModel(), errors = new Map<string, string>() }: {
  model?: QuestionnaireModel;
  errors?: ReadonlyMap<string, string>;
}) {
  const [values, setValues] = useState<Record<string, AnswerValue>>(emptyValues(model));
  return (
    <Providers>
      <QuestionnaireForm model={model} values={values} errors={errors} currency="GNF"
        onChange={(code, value) => setValues((current) => ({ ...current, [code]: value }))} />
      <output data-testid="values">{JSON.stringify(values)}</output>
    </Providers>
  );
}

describe('QuestionnaireForm', () => {
  it('le_formulaire_regroupe_les_questions_par_etape', () => {
    render(<Harness />);

    const besoin = screen.getByRole('group', { name: 'Votre besoin' });
    const vehicule = screen.getByRole('group', { name: 'Le véhicule' });
    expect(within(besoin).getByText('Analyse du besoin')).toBeInTheDocument();
    expect(within(vehicule).getByText('Déclaration du risque')).toBeInTheDocument();
    expect(within(besoin).getByLabelText('Usage du véhicule')).toBeInTheDocument();
    expect(within(vehicule).getByLabelText('Puissance fiscale')).toBeInTheDocument();
    expect(screen.queryByRole('group', { name: 'Conditions de vente' })).not.toBeInTheDocument();
    expect(within(vehicule).getByLabelText('Valeur vénale')).toHaveAccessibleDescription(/GNF/);
    expect(within(vehicule).getByLabelText('Puissance fiscale')).toHaveAccessibleDescription(/Entre 1 et 50/);
    expect(within(vehicule).getByLabelText('Puissance fiscale')).toHaveAccessibleDescription(/Déclaration contractuelle/);
    expect(within(besoin).getByLabelText('Usage du véhicule')).not.toHaveAccessibleDescription(/contractuelle/);
  });

  it('la_question_conditionnelle_apparait_quand_on_repond_oui', async () => {
    render(<Harness />);
    const antivol = screen.getByRole('group', { name: 'Antivol agréé' });
    expect(within(antivol).getByRole('radio', { name: 'Oui' })).not.toBeChecked();
    expect(within(antivol).getByRole('radio', { name: 'Non' })).not.toBeChecked();
    expect(screen.queryByLabelText("Marque de l'antivol")).not.toBeInTheDocument();

    await userEvent.click(within(antivol).getByRole('radio', { name: 'Oui' }));

    expect(screen.getByLabelText("Marque de l'antivol")).toBeInTheDocument();
    expect(JSON.parse(screen.getByTestId('values').textContent ?? '{}').antivol).toBe(true);
    await userEvent.click(within(antivol).getByRole('radio', { name: 'Non' }));
    expect(screen.queryByLabelText("Marque de l'antivol")).not.toBeInTheDocument();
    await userEvent.type(screen.getByLabelText('Valeur vénale'), '60000000');
    expect(screen.getByLabelText("Date d'achat (facultatif)")).toBeInTheDocument();
  });

  it('l_erreur_s_affiche_sous_sa_question_a_la_sortie_du_champ', async () => {
    const { rerender } = render(<Harness />);
    const puissance = screen.getByLabelText('Puissance fiscale');

    await userEvent.type(puissance, '60');
    expect(puissance).toHaveAttribute('aria-invalid', 'false');
    await userEvent.tab();

    expect(puissance).toHaveAttribute('aria-invalid', 'true');
    expect(puissance).toHaveAccessibleDescription(/Entre 1 et 50/);
    expect(screen.getByText('La valeur doit être entre 1 et 50.')).toBeInTheDocument();
    await userEvent.clear(puissance);
    await userEvent.type(puissance, '7');
    expect(screen.queryByText('La valeur doit être entre 1 et 50.')).not.toBeInTheDocument();

    rerender(<Harness errors={new Map([['/answers/usage', 'Champ obligatoire.']])} />);
    expect(screen.getByLabelText('Usage du véhicule')).toHaveAccessibleDescription('Champ obligatoire.');
  });

  it('la_liste_propose_les_libelles_des_options', async () => {
    render(<Harness />);
    const usage = screen.getByLabelText('Usage du véhicule');

    expect(within(usage).getAllByRole('option').map((option) => option.textContent)).toEqual([
      'Choisir…', 'Usage privé', 'Déplacements professionnels',
    ]);
    await userEvent.selectOptions(usage, 'Déplacements professionnels');
    expect(JSON.parse(screen.getByTestId('values').textContent ?? '{}').usage).toBe('PROFESSIONNEL');
  });
});
