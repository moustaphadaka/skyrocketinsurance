// Lecture d'un document Arazzo 1.0 servi en YAML (GET /arazzo/{name} du cœur, ou contracts/arazzo).

import { parse } from 'yaml';

/** Lit le texte YAML d'un document Arazzo 1.0.x ; refuse tout autre document. */
export function parseDocument(text) {
  const document = parse(text);
  if (document === null || typeof document !== 'object' || Array.isArray(document) || !/^1\.0\.\d+$/.test(String(document.arazzo ?? ''))) {
    throw new Error('pas un document Arazzo 1.0 (champ arazzo absent ou d’une autre version)');
  }
  return document;
}
