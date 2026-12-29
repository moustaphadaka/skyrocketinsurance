import '@testing-library/jest-dom/vitest';
import { cleanup, configure } from '@testing-library/react';
import { afterEach } from 'vitest';

// Les findBy… et waitFor attendent 1 s par défaut : sous la charge de `pnpm verify` ou de la CI, un écran qui enchaîne
// deux lectures (le devis, puis ses paiements) peut dépasser ce délai. Il est porté à 5 s, sous le délai de 15 s par
// test (vitest.shared.ts) ; un test qui réussit n'attend pas plus longtemps.
configure({ asyncUtilTimeout: 5_000 });

afterEach(() => {
  cleanup();
  sessionStorage.clear();
  localStorage.clear();
  window.history.replaceState(null, '', '/');
});
