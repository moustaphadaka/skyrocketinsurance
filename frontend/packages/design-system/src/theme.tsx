import { createContext, useContext, type CSSProperties, type ReactNode } from 'react';

/** Habillage d'un locataire (offre SaaS) : nom affiché, couleur principale, logo. */
export interface TenantTheme {
  brandName: string;
  primaryColor: string;
  logoUrl?: string;
}

export const DEFAULT_THEME: TenantTheme = { brandName: 'SkyRocket Insurance', primaryColor: '#0b4fd6' };

const HEX_COLOR = /^#(?:[0-9a-fA-F]{3}|[0-9a-fA-F]{6})$/;
const ThemeContext = createContext<TenantTheme>(DEFAULT_THEME);

/**
 * Applique le thème du locataire à son contenu. Seule une couleur hexadécimale est retenue : la valeur
 * provient d'une configuration et ne doit pas pouvoir injecter d'autres déclarations CSS.
 */
export function ThemeProvider({ theme, children }: { theme: TenantTheme; children: ReactNode }) {
  const style: CSSProperties = HEX_COLOR.test(theme.primaryColor)
    ? ({ '--sr-color-primary': theme.primaryColor } as CSSProperties)
    : {};
  return (
    <ThemeContext value={theme}>
      <div className="sr-theme" data-brand={theme.brandName} style={style}>
        {children}
      </div>
    </ThemeContext>
  );
}

/** Thème du locataire courant. */
export function useTenantTheme(): TenantTheme {
  return useContext(ThemeContext);
}
