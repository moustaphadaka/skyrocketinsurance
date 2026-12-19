import type { Problem } from './types';

/** Erreur d'API portant la réponse Problem Details (RFC 9457) : code stable, champs en cause, pistes. */
export class ApiProblemError extends Error {
  override readonly name = 'ApiProblemError';

  constructor(
    readonly status: number,
    readonly problem: Problem,
  ) {
    super(problem.title);
  }
}

const PROBLEM_JSON = 'application/problem+json';

/** Problem Details de la réponse, ou problème générique si le serveur (ou un intermédiaire) n'en fournit pas. */
export async function problemOf(response: Response): Promise<Problem> {
  if (response.headers.get('Content-Type')?.startsWith(PROBLEM_JSON)) {
    try {
      return (await response.json()) as Problem;
    } catch {
      // corps illisible : problème générique ci-dessous
    }
  }
  return {
    type: 'about:blank',
    title: response.statusText || `Réponse HTTP ${response.status} inattendue`,
    status: response.status,
    code: 'UNEXPECTED_RESPONSE',
    retryable: response.status === 429 || response.status >= 500,
  };
}
