import { describe, expect, it, vi } from 'vitest';
import { remotesFrom } from './federated-remotes';

const App = () => null;

describe('remotesFrom', () => {
  it('charge le module exposé par le distant à chaque tentative', async () => {
    const loadRemote = vi.fn().mockRejectedValueOnce(new Error('distant injoignable')).mockResolvedValueOnce({ default: App });
    const remotes = remotesFrom(loadRemote);

    await expect(remotes.productStudio()).rejects.toThrow('distant injoignable');
    await expect(remotes.productStudio()).resolves.toEqual({ default: App });
    expect(loadRemote).toHaveBeenCalledTimes(2);
    expect(loadRemote).toHaveBeenNthCalledWith(2, 'mfe_product_studio/App');
  });

  it('charge l’administration depuis son propre distant', async () => {
    const loadRemote = vi.fn().mockResolvedValue({ default: App });

    await expect(remotesFrom(loadRemote).admin()).resolves.toEqual({ default: App });
    expect(loadRemote).toHaveBeenCalledWith('mfe_admin/App');
  });

  it('charge la corbeille depuis son propre distant', async () => {
    const loadRemote = vi.fn().mockResolvedValue({ default: App });

    await expect(remotesFrom(loadRemote).tasks()).resolves.toEqual({ default: App });
    expect(loadRemote).toHaveBeenCalledWith('mfe_tasks/App');
  });

  it('charge la souscription depuis son propre distant', async () => {
    const loadRemote = vi.fn().mockResolvedValue({ default: App });

    await expect(remotesFrom(loadRemote).subscription()).resolves.toEqual({ default: App });
    expect(loadRemote).toHaveBeenCalledWith('mfe_subscription/App');
  });

  it('charge la console de revue depuis son propre distant', async () => {
    const loadRemote = vi.fn().mockResolvedValue({ default: App });

    await expect(remotesFrom(loadRemote).docaiReview()).resolves.toEqual({ default: App });
    expect(loadRemote).toHaveBeenCalledWith('mfe_docai_review/App');
  });

  it('échoue quand le runtime ne rend aucun module', async () => {
    const remotes = remotesFrom(vi.fn().mockResolvedValue(null));

    await expect(remotes.productStudio()).rejects.toThrow('mfe_product_studio/App');
  });
});
