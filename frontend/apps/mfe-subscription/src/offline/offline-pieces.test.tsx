import { openVault } from '@skyrocket/offline';
import { screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { setupServer } from 'msw/node';
import { afterAll, afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';
import { drafts, keepDraftOffline, useOfflineEnvironment } from './offline-test-support';

const server = setupServer();
beforeAll(() => server.listen({ onUnhandledFrame: 'error' }));
afterEach(() => {
  server.resetHandlers();
  vi.unstubAllGlobals();
});
afterAll(() => server.close());
useOfflineEnvironment();

/** Ce que le canvas factice a dû dessiner : la photo réduite et réencodée. */
let drawn: { width: number; height: number; type?: string; quality?: number }[] = [];

beforeEach(() => {
  drawn = [];
  // jsdom ne décode ni ne dessine d'image : le navigateur est simulé au plus près (décodage, canvas hors écran).
  vi.stubGlobal('createImageBitmap', async () => ({ width: 4000, height: 3000, close: () => undefined }));
  vi.stubGlobal(
    'OffscreenCanvas',
    class {
      constructor(
        readonly width: number,
        readonly height: number,
      ) {}
      getContext() {
        return { drawImage: () => undefined };
      }
      async convertToBlob(options: { type: string; quality: number }) {
        drawn.push({ width: this.width, height: this.height, ...options });
        return new Blob([new Uint8Array(2048)], { type: options.type });
      }
    },
  );
});

async function vaultBlob(id: string): Promise<Blob | undefined> {
  return (await openVault('agent-1')).getBlob(id);
}

async function addPiece(type: string, file: File) {
  await userEvent.selectOptions(screen.getByLabelText('Type de pièce'), type);
  await userEvent.upload(screen.getByLabelText('Ajouter une pièce'), file);
}

describe('pièces capturées hors ligne', () => {
  it('une_piece_photographiee_hors_ligne_est_gardee_compressee', async () => {
    await keepDraftOffline(server);

    const input = screen.getByLabelText('Ajouter une pièce');
    expect(input).toHaveAttribute('accept', 'image/*,application/pdf');
    expect(input).toHaveAttribute('capture', 'environment');
    await addPiece('IDENTITY', new File([new Uint8Array(6_000_000)], 'cni.png', { type: 'image/png' }));

    const pieces = within(await screen.findByRole('list', { name: 'Pièces gardées' }));
    expect(await pieces.findByText(/Pièce d’identité/)).toHaveTextContent('Pièce d’identité — cni.jpg (2 Ko)');
    expect(drawn).toEqual([{ width: 1600, height: 1200, type: 'image/jpeg', quality: 0.8 }]);
    const [draft] = await drafts();
    expect(draft!.pieces).toEqual([
      { id: expect.any(String), type: 'IDENTITY', fileName: 'cni.jpg', mimeType: 'image/jpeg', size: 2048 },
    ]);
    const kept = await vaultBlob(draft!.pieces[0]!.id);
    expect(kept?.type).toBe('image/jpeg');
    expect(kept?.size).toBe(2048);
  });

  it('une_photo_deja_legere_est_gardee_telle_quelle', async () => {
    vi.stubGlobal('createImageBitmap', async () => ({ width: 1200, height: 760, close: () => undefined }));
    await keepDraftOffline(server);

    await addPiece('IDENTITY', new File([new Uint8Array(76_590)], 'cni.png', { type: 'image/png' }));

    const pieces = within(await screen.findByRole('list', { name: 'Pièces gardées' }));
    expect(await pieces.findByText(/Pièce d’identité/)).toHaveTextContent('Pièce d’identité — cni.png (75 Ko)');
    expect(drawn).toEqual([]);
    const [draft] = await drafts();
    expect(draft!.pieces[0]).toMatchObject({ fileName: 'cni.png', mimeType: 'image/png', size: 76_590 });
    expect((await vaultBlob(draft!.pieces[0]!.id))?.size).toBe(76_590);
  });

  it('un_pdf_est_garde_tel_quel', async () => {
    await keepDraftOffline(server);
    const bytes = new Uint8Array([37, 80, 68, 70, 45, 49, 46, 55, 10, 1, 2, 3]);

    await addPiece('VEHICLE_REGISTRATION', new File([bytes], 'carte-grise.pdf', { type: 'application/pdf' }));

    expect(await screen.findByText('Carte grise — carte-grise.pdf (1 Ko)')).toBeInTheDocument();
    expect(drawn).toEqual([]);
    const [draft] = await drafts();
    const kept = await vaultBlob(draft!.pieces[0]!.id);
    expect(kept?.type).toBe('application/pdf');
    expect(new Uint8Array(await kept!.arrayBuffer())).toEqual(bytes);
  });

  it('une_piece_trop_lourde_est_refusee', async () => {
    await keepDraftOffline(server);

    await addPiece('VEHICLE_REGISTRATION', new File([new Uint8Array(11 * 1024 * 1024)], 'scan.pdf', { type: 'application/pdf' }));

    expect(await screen.findByRole('alert')).toHaveTextContent(
      'Cette pièce dépasse 10 Mo : reprenez la photo ou réduisez le PDF.',
    );
    expect((await drafts())[0]!.pieces).toEqual([]);
  });

  it('une_photo_illisible_est_refusee', async () => {
    await keepDraftOffline(server);
    vi.stubGlobal('createImageBitmap', async () => {
      throw new DOMException('Format non pris en charge', 'InvalidStateError');
    });

    await addPiece('VEHICLE_PHOTO', new File([new Uint8Array(10)], 'photo.heic', { type: 'image/heic' }));

    expect(await screen.findByRole('alert')).toHaveTextContent('Cette photo n’a pas pu être lue : reprenez-la.');
    expect((await drafts())[0]!.pieces).toEqual([]);
  });

  it('une_piece_se_retire', async () => {
    await keepDraftOffline(server);
    await addPiece('IDENTITY', new File([new Uint8Array(500)], 'cni.jpg', { type: 'image/jpeg' }));
    await screen.findByText(/Pièce d’identité —/);
    const [{ pieces: [piece] = [] } = { pieces: [] }] = await drafts();

    await userEvent.click(screen.getByRole('button', { name: 'Retirer Pièce d’identité' }));

    await vi.waitFor(async () => expect((await drafts())[0]!.pieces).toEqual([]));
    expect(screen.queryByText(/Pièce d’identité —/)).not.toBeInTheDocument();
    expect(await vaultBlob(piece!.id)).toBeUndefined();
  });

  it('la_saisie_du_brouillon_se_reprend', async () => {
    await keepDraftOffline(server);
    await addPiece('IDENTITY', new File([new Uint8Array(500)], 'cni.jpg', { type: 'image/jpeg' }));
    await screen.findByText(/Pièce d’identité —/);
    const [before] = await drafts();

    await userEvent.click(screen.getByRole('link', { name: 'Reprendre la saisie' }));
    const power = await screen.findByLabelText('Puissance fiscale');
    expect(power).toHaveValue('7');
    expect(screen.getByLabelText('Date d’effet')).toHaveValue('2027-01-15');
    await userEvent.clear(power);
    await userEvent.type(power, '9');
    await userEvent.click(screen.getByRole('button', { name: 'Enregistrer' }));

    expect(await screen.findByRole('heading', { level: 1, name: 'Brouillon de devis' })).toBeInTheDocument();
    const [after, ...others] = await drafts();
    expect(others).toEqual([]);
    expect(after).toMatchObject({ id: before!.id, pieces: before!.pieces, status: 'PENDING' });
    expect(after!.draft.inputs['puissanceFiscale']).toBe('9');
    expect(window.location.pathname).toBe(`/souscription/brouillons/${before!.id}`);
  });
});
