import type { Policy, PolicyEndorsementSimulation, PolicyTransaction } from '@skyrocket/api-client';
import { cleanup, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';
import { setupServer } from 'msw/node';
import { afterAll, afterEach, beforeAll, describe, expect, it } from 'vitest';
import { API, renderSubscription } from '../clients/test-support';
import { ANSWERS, problem, QUESTIONNAIRE_OFFER, text } from '../quotes/fixtures';
import {
  attestation,
  DOWNGRADE_SIMULATION,
  ENDORSEMENT,
  ENDORSEMENT_INVOICE,
  ENDORSEMENT_REFUND,
  ENDORSEMENT_SIMULATION,
  NEW_BUSINESS,
  policy,
  POLICY_ID,
  templates,
  transactions,
  policyCommissions,
} from './policy-fixtures';

const server = setupServer();
beforeAll(() => server.listen({ onUnhandledFrame: 'error' }));
afterEach(() => {
  cleanup();
  server.resetHandlers();
});
afterAll(() => server.close());

const POLICY = `${API}/api/v1/policies/${POLICY_ID}`;

/** Contrat en vigueur déclaré par le questionnaire, que l'agent peut modifier par avenant. */
function endorsable(extra: Partial<Policy> = {}): Policy {
  return policy({ answers: { ...ANSWERS, immatriculation: 'RC-4521-AB' }, _templates: templates('endorsePolicy'), ...extra });
}

interface Calls {
  simulations: unknown[];
  endorsements: { ifMatch: string | null; body: unknown }[];
  reads: number;
}

/**
 * Sert le contrat (relu à chaque appel), son offre à questionnaire, son attestation et son historique ; la
 * simulation rend `simulation` ; la confirmation rend `onEndorse` (par défaut, le contrat relu).
 */
function serve(
  read: () => Policy,
  history: () => PolicyTransaction[],
  simulation: PolicyEndorsementSimulation,
  onEndorse?: (calls: Calls) => Response | undefined,
): Calls {
  const calls: Calls = { simulations: [], endorsements: [], reads: 0 };
  server.use(
    http.get(`${API}/api/v1/catalog/products/AUTO-PART-GN/versions/0.1/offer`, () => HttpResponse.json(QUESTIONNAIRE_OFFER)),
    http.get(POLICY, () => {
      calls.reads += 1;
      const current = read();
      return HttpResponse.json(current, { headers: { ETag: `"${current.version}"` } });
    }),
    http.get(`${POLICY}/attestation`, () => HttpResponse.json(attestation(), { headers: { ETag: '"0"' } })),
    http.get(`${POLICY}/commissions`, () => HttpResponse.json(policyCommissions())),
    http.get(`${POLICY}/transactions`, () => HttpResponse.json(transactions(...history()))),
    http.post(`${POLICY}/endorsement-simulations`, async ({ request }) => {
      calls.simulations.push(await request.json());
      return HttpResponse.json(simulation);
    }),
    http.post(`${POLICY}/endorsements`, async ({ request }) => {
      calls.endorsements.push({ ifMatch: request.headers.get('If-Match'), body: await request.json() });
      const answer = onEndorse?.(calls);
      if (answer) return answer;
      const current = read();
      return HttpResponse.json(current, { headers: { ETag: `"${current.version}"` } });
    }),
  );
  return calls;
}

/** Ouvre le formulaire d'avenant depuis la gestion du contrat. */
async function openForm(): Promise<HTMLElement> {
  const manage = await screen.findByRole('region', { name: 'Gestion du contrat' });
  await userEvent.click(within(manage).getByRole('button', { name: 'Modifier le contrat' }));
  return manage;
}

/** Motif et date d'effet de l'avenant. */
async function fillReason(form: HTMLElement, reason: string) {
  await userEvent.selectOptions(within(form).getByLabelText('Motif'), reason);
  await userEvent.type(within(form).getByLabelText('Date d’effet'), '2027-04-15');
}

/** Passe la puissance fiscale de 7 à 9 CV. */
async function raisePower(form: HTMLElement) {
  const power = await within(form).findByLabelText('Puissance fiscale (CV)');
  await userEvent.clear(power);
  await userEvent.type(power, '9');
}

/** Valeur d'un fait (dt/dd) d'une région, par son libellé. */
function fact(region: HTMLElement, label: string): string {
  const term = within(region).getByText(label, { selector: 'dt' });
  return text(term.nextElementSibling as HTMLElement);
}

describe('avenant tarifé', () => {
  it('la_simulation_d_un_changement_de_puissance_montre_la_prime_complementaire', async () => {
    const calls = serve(endorsable, () => [NEW_BUSINESS], ENDORSEMENT_SIMULATION);
    renderSubscription(`/souscription/contrats/${POLICY_ID}`);

    const form = await openForm();
    // Seules les questions contractuelles se modifient ; l'usage (besoin) n'y est pas.
    expect(within(form).queryByLabelText('Usage du véhicule')).toBeNull();
    expect((await within(form).findByLabelText('Puissance fiscale (CV)') as HTMLInputElement).value).toBe('7');
    await fillReason(form, 'Modification du risque');
    await raisePower(form);
    expect(within(form).queryByRole('button', { name: 'Confirmer l’avenant' })).toBeNull();
    await userEvent.click(within(form).getByRole('button', { name: 'Simuler l’avenant' }));

    const simulated = await within(form).findByRole('region', { name: 'Avenant simulé' });
    const changes = within(simulated).getByRole('table', { name: 'Déclaration modifiée' });
    expect(text(changes)).toContain('Puissance fiscale (CV)');
    expect(text(within(changes).getAllByRole('row')[1]!)).toBe('Puissance fiscale (CV)79');
    expect(fact(simulated, 'Prime annuelle avant')).toBe('162 000 FG');
    expect(fact(simulated, 'Prime annuelle après')).toBe('189 000 FG');
    expect(fact(simulated, 'Prime complémentaire')).toBe('20 250 FG');
    expect(fact(simulated, 'Attestation')).toBe('Inchangée');
    expect(calls.simulations).toEqual([{ effectiveOn: '2027-04-15', reason: 'RISK_CHANGE', answers: { puissanceFiscale: 9 } }]);
    expect(within(form).getByRole('button', { name: 'Confirmer l’avenant' })).toBeTruthy();
  });

  it('une_formule_moins_chere_montre_la_ristourne', async () => {
    const calls = serve(() => endorsable({ plan: 'TIERS_PLUS' }), () => [NEW_BUSINESS], DOWNGRADE_SIMULATION);
    renderSubscription(`/souscription/contrats/${POLICY_ID}`);

    const form = await openForm();
    await fillReason(form, 'Changement de formule');
    await userEvent.selectOptions(within(form).getByLabelText('Formule'), 'Tiers');
    await userEvent.click(within(form).getByRole('button', { name: 'Simuler l’avenant' }));

    const simulated = await within(form).findByRole('region', { name: 'Avenant simulé' });
    expect(fact(simulated, 'Formule')).toBe('Tiers Plus → Tiers');
    expect(fact(simulated, 'Ristourne')).toBe('15 000 FG');
    expect(within(simulated).queryByText('Prime complémentaire', { selector: 'dt' })).toBeNull();
    expect(calls.simulations).toEqual([{ effectiveOn: '2027-04-15', reason: 'PLAN_CHANGE', plan: 'TIERS' }]);
  });

  it('la_remise_n_est_pas_proposee', async () => {
    serve(endorsable, () => [NEW_BUSINESS], ENDORSEMENT_SIMULATION);
    renderSubscription(`/souscription/contrats/${POLICY_ID}`);

    const form = await openForm();
    await fillReason(form, 'Modification du risque');
    await raisePower(form);
    await userEvent.click(within(form).getByRole('button', { name: 'Simuler l’avenant' }));
    await within(form).findByRole('region', { name: 'Avenant simulé' });

    // L'avenant se tarifie au barème : ni remise, ni champ pour en saisir une.
    expect(within(form).queryByLabelText(/remise/i)).toBeNull();
    expect(text(form)).not.toMatch(/remise/i);
  });

  it('confirmer_inscrit_l_avenant_a_l_historique', async () => {
    let endorsed = false;
    const calls = serve(
      () => (endorsed ? endorsable({ version: 1, invoices: [...policy().invoices, ENDORSEMENT_INVOICE] }) : endorsable()),
      () => (endorsed ? [NEW_BUSINESS, ENDORSEMENT] : [NEW_BUSINESS]),
      ENDORSEMENT_SIMULATION,
      () => {
        endorsed = true;
        return undefined;
      },
    );
    renderSubscription(`/souscription/contrats/${POLICY_ID}`);

    const form = await openForm();
    await fillReason(form, 'Modification du risque');
    await raisePower(form);
    await userEvent.type(within(form).getByLabelText('Note (facultative)'), 'Nouveau moteur');
    await userEvent.click(within(form).getByRole('button', { name: 'Simuler l’avenant' }));
    await within(form).findByRole('region', { name: 'Avenant simulé' });
    await userEvent.click(within(form).getByRole('button', { name: 'Confirmer l’avenant' }));

    expect(await screen.findByText('Avenant enregistré.')).toBeTruthy();
    const history = screen.getByRole('table', { name: 'Historique du contrat' });
    await waitFor(() => expect(within(history).getAllByRole('row')).toHaveLength(3));
    const row = text(within(history).getAllByRole('row')[2]!);
    expect(row).toContain('Avenant');
    expect(row).toContain('Modification du risque');
    expect(row).toContain('Puissance fiscale (CV) : 7 → 9');
    expect(row).toContain('Prime complémentaire 20 250 FG');
    const invoices = screen.getByRole('table', { name: 'Quittances' });
    await waitFor(() => expect(within(invoices).getByRole('rowheader', { name: 'QUI-2027-000006' })).toBeTruthy());
    expect(text(within(invoices).getByRole('rowheader', { name: 'QUI-2027-000006' }).closest('tr')!)).toContain(
      'Prime complémentaire — avenant n°2',
    );
    expect(calls.endorsements).toEqual([
      {
        ifMatch: '"0"',
        body: { effectiveOn: '2027-04-15', reason: 'RISK_CHANGE', answers: { puissanceFiscale: 9 }, note: 'Nouveau moteur' },
      },
    ]);
  });

  it('un_contrat_change_entre_temps_est_relu_sur_412', async () => {
    let version = 0;
    const calls = serve(
      () => endorsable({ version }),
      () => [NEW_BUSINESS],
      ENDORSEMENT_SIMULATION,
      (seen) => {
        if (seen.endorsements.length === 1) {
          // Un autre agent a modifié le contrat entre-temps.
          version = 1;
          return problem(412, 'PRECONDITION_FAILED');
        }
        return undefined;
      },
    );
    renderSubscription(`/souscription/contrats/${POLICY_ID}`);

    const form = await openForm();
    await fillReason(form, 'Modification du risque');
    await raisePower(form);
    await userEvent.click(within(form).getByRole('button', { name: 'Simuler l’avenant' }));
    await within(form).findByRole('region', { name: 'Avenant simulé' });
    const reads = calls.reads;
    await userEvent.click(within(form).getByRole('button', { name: 'Confirmer l’avenant' }));

    expect(await within(form).findByRole('alert')).toHaveTextContent(
      'Le contrat a changé entre-temps : il vient d’être relu, simulez à nouveau l’avenant.',
    );
    await waitFor(() => expect(calls.reads).toBeGreaterThan(reads));
    // La simulation d'avant ne vaut plus : elle se refait sur le contrat relu, puis se confirme sous son ETag.
    expect(within(form).queryByRole('region', { name: 'Avenant simulé' })).toBeNull();
    await userEvent.click(within(form).getByRole('button', { name: 'Simuler l’avenant' }));
    await within(form).findByRole('region', { name: 'Avenant simulé' });
    await userEvent.click(within(form).getByRole('button', { name: 'Confirmer l’avenant' }));

    expect(await screen.findByText('Avenant enregistré.')).toBeTruthy();
    expect(calls.endorsements.map((call) => call.ifMatch)).toEqual(['"0"', '"1"']);
  });

  it('les_quittances_d_avenant_se_nomment_par_leur_avenant', async () => {
    serve(
      () => endorsable({ invoices: [...policy().invoices, ENDORSEMENT_INVOICE, ENDORSEMENT_REFUND] }),
      () => [NEW_BUSINESS],
      ENDORSEMENT_SIMULATION,
    );
    renderSubscription(`/souscription/contrats/${POLICY_ID}`);

    const invoices = await screen.findByRole('table', { name: 'Quittances' });
    const row = (number: string) => text(within(invoices).getByRole('rowheader', { name: number }).closest('tr')!);
    expect(row('QUI-2027-000006')).toContain('Prime complémentaire — avenant n°2');
    expect(row('QUI-2027-000006')).toContain('20 250 FG');
    expect(row('QUI-2027-000007')).toContain('Ristourne — avenant n°3');
    expect(row('QUI-2027-000007')).toContain('À rembourser');
  });
});
