import { render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { useState } from 'react';
import { describe, expect, it, vi } from 'vitest';
import { RemoteBoundary } from './index';

function Explosive({ fail }: { fail: boolean }) {
  if (fail) {
    throw new Error('remoteEntry.js introuvable');
  }
  return <p>Module chargé</p>;
}

describe('RemoteBoundary', () => {
  it('affiche le microfrontend quand il fonctionne', () => {
    render(
      <RemoteBoundary name="Usine à produits">
        <Explosive fail={false} />
      </RemoteBoundary>,
    );
    expect(screen.getByText('Module chargé')).toBeInTheDocument();
  });

  it('remplace un microfrontend en échec par un message, sans casser le reste', () => {
    vi.spyOn(console, 'error').mockImplementation(() => {});
    render(
      <>
        <nav>Menu du shell</nav>
        <RemoteBoundary name="Usine à produits">
          <Explosive fail />
        </RemoteBoundary>
      </>,
    );
    expect(screen.getByRole('alert')).toHaveTextContent('Module indisponible');
    expect(screen.getByRole('alert')).toHaveTextContent('Usine à produits');
    expect(screen.getByText('Menu du shell')).toBeInTheDocument();
  });

  it('parle anglais quand l’interface est en anglais', () => {
    vi.spyOn(console, 'error').mockImplementation(() => {});
    render(
      <RemoteBoundary name="Product studio" locale="en">
        <Explosive fail />
      </RemoteBoundary>,
    );
    expect(screen.getByRole('alert')).toHaveTextContent('Module unavailable');
  });

  it('réessaie le chargement à la demande', async () => {
    vi.spyOn(console, 'error').mockImplementation(() => {});
    function Harness() {
      const [fail, setFail] = useState(true);
      return (
        <>
          <button type="button" onClick={() => setFail(false)}>
            réparer
          </button>
          <RemoteBoundary name="Usine à produits">
            <Explosive fail={fail} />
          </RemoteBoundary>
        </>
      );
    }
    render(<Harness />);
    await userEvent.click(screen.getByRole('button', { name: 'réparer' }));
    await userEvent.click(screen.getByRole('button', { name: 'Réessayer' }));
    expect(screen.getByText('Module chargé')).toBeInTheDocument();
  });

  it('prévient le shell quand l’utilisateur réessaie', async () => {
    vi.spyOn(console, 'error').mockImplementation(() => {});
    const onRetry = vi.fn();
    render(
      <RemoteBoundary name="Usine à produits" onRetry={onRetry}>
        <Explosive fail />
      </RemoteBoundary>,
    );
    await userEvent.click(screen.getByRole('button', { name: 'Réessayer' }));
    expect(onRetry).toHaveBeenCalledOnce();
  });
});
