import { render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { describe, expect, it, vi } from 'vitest';
import { Button, MoneyText, PageHeader, StatusBadge, ThemeProvider } from './index';

const normalize = (text: string | null) => (text ?? '').replace(/[\u202f\u00a0]/g, ' ');

describe('ThemeProvider', () => {
  it('pose la couleur principale du locataire en variable CSS', () => {
    render(
      <ThemeProvider theme={{ brandName: 'SkyRocket', primaryColor: '#0b5fff' }}>
        <p>contenu</p>
      </ThemeProvider>,
    );
    const root = screen.getByText('contenu').parentElement;
    expect(root?.style.getPropertyValue('--sr-color-primary')).toBe('#0b5fff');
    expect(root).toHaveAttribute('data-brand', 'SkyRocket');
  });

  it('ignore une couleur qui n’est pas hexadécimale', () => {
    render(
      <ThemeProvider theme={{ brandName: 'X', primaryColor: 'red; background: url(x)' }}>
        <p>contenu</p>
      </ThemeProvider>,
    );
    expect(screen.getByText('contenu').parentElement?.style.getPropertyValue('--sr-color-primary')).toBe('');
  });
});

describe('composants', () => {
  it('Button est un bouton simple par défaut et transmet le clic', async () => {
    const onClick = vi.fn();
    render(<Button onClick={onClick}>Publier</Button>);
    const button = screen.getByRole('button', { name: 'Publier' });
    expect(button).toHaveAttribute('type', 'button');
    expect(button).toHaveAttribute('data-variant', 'primary');
    await userEvent.click(button);
    expect(onClick).toHaveBeenCalledOnce();
  });

  it('MoneyText écrit un montant dans la langue de l’interface', () => {
    render(<MoneyText money={{ amount: '1685000', currency: 'GNF' }} locale="fr" />);
    expect(normalize(screen.getByText(/685/).textContent)).toBe('1 685 000 FG');
  });

  it('StatusBadge porte sa tonalité', () => {
    render(<StatusBadge tone="success">Publiée</StatusBadge>);
    expect(screen.getByText('Publiée')).toHaveAttribute('data-tone', 'success');
  });

  it('PageHeader titre la page', () => {
    render(<PageHeader title="Catalogue" subtitle="Produits publiés" actions={<Button>Action</Button>} />);
    expect(screen.getByRole('heading', { level: 1, name: 'Catalogue' })).toBeInTheDocument();
    expect(screen.getByText('Produits publiés')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Action' })).toBeInTheDocument();
  });
});
