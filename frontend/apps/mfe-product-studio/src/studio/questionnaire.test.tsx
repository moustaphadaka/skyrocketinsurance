import type { ProductDefinition, Problem } from '@skyrocket/api-client';
import { studioVersion } from '@skyrocket/api-client/testing';
import { screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';
import { setupServer } from 'msw/node';
import { afterAll, afterEach, beforeAll, describe, expect, it } from 'vitest';
import { QUESTIONNAIRE, questionnaireDefinition } from './questionnaire-fixtures';
import { questionnaireFromVariables } from './questionnaire-state';
import { PRICING } from './questionnaire-fixtures';
import { API, draft, draftApi, packHandler, renderStudio, VERSION_PATH } from './test-utils';

const server = setupServer(packHandler());
beforeAll(() => server.listen({ onUnhandledFrame: 'error' }));
afterEach(() => server.resetHandlers());
afterAll(() => server.close());

const PAGE = '/produits/atelier/AUTO-TEST-GN/1.0';

/** Version publiée (lecture seule) de la définition donnée. */
function published(definition: ProductDefinition) {
  return studioVersion({ status: 'PUBLISHED', definition });
}

function text(element: Element): string {
  return (element.textContent ?? '').replace(/[\u00a0\u202f]/g, ' ');
}

async function openTab() {
  await userEvent.click(await screen.findByRole('tab', { name: 'Questionnaire' }));
}

describe('atelier : questionnaire', () => {
  it('l_onglet_questionnaire_liste_les_etapes_et_les_questions', async () => {
    server.use(...draftApi(() => published(questionnaireDefinition(QUESTIONNAIRE))).handlers);
    renderStudio('fr', PAGE);

    await openTab();

    const vehicle = await screen.findByRole('region', { name: 'Le véhicule' });
    expect(text(vehicle)).toContain('Déclaration du risque');
    const table = within(vehicle).getByRole('table');
    expect(within(table).getAllByRole('columnheader').map((cell) => cell.textContent)).toEqual([
      'Code', 'Libellé', 'Type', 'Variable', 'Obligatoire', 'Portée contractuelle', 'Condition',
    ]);
    const rows = within(table).getAllByRole('row').slice(1);
    expect(rows.map((row) => within(row).getAllByRole('cell')[0]?.textContent)).toEqual([
      'puissanceFiscale', 'energie', 'antivol', 'antivolMarque',
    ]);
    expect(text(rows[1]!)).toContain('Liste (Essence, Gazole)');
    expect(text(rows[3]!)).toContain('antivol : Oui');
    expect(text(screen.getByRole('region', { name: 'Votre besoin' }))).toContain('Analyse du besoin');
    expect(text(screen.getByRole('region', { name: 'Conditions' }))).toContain('Conditions de vente');
  });

  it('sans_questionnaire_l_onglet_le_dit', async () => {
    server.use(...draftApi(() => published(questionnaireDefinition())).handlers);
    renderStudio('fr', PAGE);

    await openTab();

    expect(
      await screen.findByText('Cette version n’a pas de questionnaire : la vente demande chaque variable tarifaire.'),
    ).toBeInTheDocument();
    expect(screen.queryByRole('region', { name: 'Aperçu mobile' })).not.toBeInTheDocument();
  });

  it('l_apercu_mobile_applique_les_conditions', async () => {
    server.use(...draftApi(() => published(questionnaireDefinition(QUESTIONNAIRE))).handlers);
    renderStudio('fr', PAGE);

    await openTab();

    const preview = await screen.findByRole('region', { name: 'Aperçu mobile' });
    expect(within(preview).getByLabelText('Puissance fiscale (CV)')).toBeInTheDocument();
    expect(within(preview).getByText('Entre 1 et 50.')).toBeInTheDocument();
    expect(within(preview).queryByLabelText("Marque de l'antivol")).not.toBeInTheDocument();
    await userEvent.click(within(within(preview).getByRole('group', { name: 'Antivol agréé' })).getByRole('radio', { name: 'Oui' }));
    expect(within(preview).getByLabelText("Marque de l'antivol")).toBeInTheDocument();
  });

  it('l_editeur_cree_le_questionnaire_depuis_les_variables_et_l_enregistre', async () => {
    let sent: { ifMatch: string | null; body: ProductDefinition } | undefined;
    server.use(
      ...draftApi(() => draft(questionnaireDefinition())).handlers,
      http.put(`${API}${VERSION_PATH}/definition`, async ({ request }) => {
        const body = (await request.json()) as ProductDefinition;
        sent = { ifMatch: request.headers.get('if-match'), body };
        return HttpResponse.json(draft(body), { headers: { ETag: '"4"' } });
      }),
    );
    renderStudio('fr', PAGE);

    await openTab();
    await userEvent.click(await screen.findByRole('button', { name: 'Créer le questionnaire depuis les variables' }));
    const form = await screen.findByRole('form', { name: 'Questionnaire' });
    expect(within(form).getByRole('group', { name: 'Étape 1' })).toBeInTheDocument();
    expect(within(form).getAllByRole('group', { name: /^Question \d+$/ })).toHaveLength(5);
    await userEvent.click(within(form).getByRole('button', { name: 'Enregistrer' }));

    expect(await screen.findByRole('status')).toHaveTextContent('Questionnaire enregistré.');
    expect(sent?.ifMatch).toBe('"3"');
    expect(sent?.body.questionnaire).toEqual(questionnaireFromVariables(PRICING));
    expect(sent?.body.pricing).toEqual(PRICING);
  });

  it('l_editeur_ajoute_une_question_conditionnelle', async () => {
    let body: ProductDefinition | undefined;
    const error: Problem = {
      type: 'https://api.skyrocket.example/problems/validation-failed',
      title: 'Requête invalide',
      status: 400,
      code: 'VALIDATION_FAILED',
      retryable: false,
      errors: [{ pointer: '/questionnaire/questions/7/code', code: 'INVALID_VALUE', message: 'Code de question en double : antivolMarque.' }],
    };
    server.use(
      ...draftApi(() => draft(questionnaireDefinition(QUESTIONNAIRE))).handlers,
      http.put(`${API}${VERSION_PATH}/definition`, async ({ request }) => {
        body = (await request.json()) as ProductDefinition;
        return HttpResponse.json(error, { status: 400, headers: { 'Content-Type': 'application/problem+json' } });
      }),
    );
    renderStudio('fr', PAGE);

    await openTab();
    await userEvent.click(await screen.findByRole('button', { name: 'Modifier le questionnaire' }));
    const form = await screen.findByRole('form', { name: 'Questionnaire' });
    await userEvent.click(within(form).getByRole('button', { name: 'Ajouter une question' }));
    const question = within(form).getByRole('group', { name: 'Question 8' });
    await userEvent.type(within(question).getByRole('textbox', { name: 'Code' }), 'antivolMarque');
    await userEvent.selectOptions(within(question).getByRole('combobox', { name: 'Étape' }), 'VEHICULE');
    await userEvent.selectOptions(within(question).getByRole('combobox', { name: 'Type' }), 'TEXT');
    await userEvent.type(within(question).getByRole('textbox', { name: 'Libellé (français)' }), 'Numéro de série');
    await userEvent.type(within(question).getByRole('textbox', { name: 'Libellé (anglais)' }), 'Serial number');
    await userEvent.click(within(question).getByRole('checkbox', { name: 'Portée contractuelle' }));
    await userEvent.selectOptions(within(question).getByRole('combobox', { name: 'Poser seulement si' }), 'antivol');
    await userEvent.selectOptions(within(question).getByRole('combobox', { name: 'Réponse attendue' }), 'true');
    await userEvent.click(within(form).getByRole('button', { name: 'Enregistrer' }));

    expect(await within(question).findByRole('textbox', { name: 'Code' })).toHaveAccessibleDescription(
      'Code de question en double : antivolMarque.',
    );
    expect(body?.questionnaire?.questions[7]).toEqual({
      code: 'antivolMarque',
      step: 'VEHICULE',
      type: 'TEXT',
      label: { fr: 'Numéro de série', en: 'Serial number' },
      required: true,
      contractual: true,
      showIf: [{ question: 'antivol', values: [true] }],
    });
  });
});
