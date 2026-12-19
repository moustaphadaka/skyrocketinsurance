import { fireEvent, render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { describe, expect, it, vi } from 'vitest';
import { Link, ShellRouter, useShellLocation } from './router';

function Where() {
  const { path } = useShellLocation();
  return <output>{path}</output>;
}

function renderAt(path: string) {
  window.history.replaceState(null, '', path);
  render(
    <ShellRouter>
      <nav>
        <Link to="/produits/catalogue" activePrefix="/produits">
          Usine à produits
        </Link>
        <Link to="/">Accueil</Link>
      </nav>
      <Where />
    </ShellRouter>,
  );
}

describe('ShellRouter', () => {
  it('lit le chemin courant de l’adresse', () => {
    renderAt('/produits/catalogue?page=2');
    expect(screen.getByRole('status')).toHaveTextContent('/produits/catalogue?page=2');
    expect(screen.getByRole('link', { name: 'Usine à produits' })).toHaveAttribute('aria-current', 'page');
    expect(screen.getByRole('link', { name: 'Accueil' })).not.toHaveAttribute('aria-current');
  });

  it('navigue sans recharger la page et prévient les routeurs des microfrontends', async () => {
    renderAt('/');
    const popstate = vi.fn();
    window.addEventListener('popstate', popstate);

    await userEvent.click(screen.getByRole('link', { name: 'Usine à produits' }));

    expect(window.location.pathname).toBe('/produits/catalogue');
    expect(screen.getByRole('status')).toHaveTextContent('/produits/catalogue');
    expect(popstate).toHaveBeenCalledOnce();
    window.removeEventListener('popstate', popstate);
  });

  it('suit le bouton Précédent du navigateur', () => {
    renderAt('/');
    window.history.pushState(null, '', '/produits/catalogue');
    fireEvent(window, new PopStateEvent('popstate'));
    expect(screen.getByRole('status')).toHaveTextContent('/produits/catalogue');
  });

  it('laisse le navigateur ouvrir un nouvel onglet (Ctrl+clic)', () => {
    renderAt('/');
    fireEvent.click(screen.getByRole('link', { name: 'Usine à produits' }), { ctrlKey: true });
    expect(screen.getByRole('status')).toHaveTextContent(/^\/$/);
  });
});
