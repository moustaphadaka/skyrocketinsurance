import type { components as catalog } from './generated/catalog';
import type { components as platform } from './generated/platform';

export type Problem = catalog['schemas']['Problem'];
export type Link = catalog['schemas']['Link'];
export type CatalogProduct = catalog['schemas']['CatalogProduct'];
export type CatalogProductPage = catalog['schemas']['CatalogProductPage'];
export type CatalogProductVersion = catalog['schemas']['CatalogProductVersion'];
export type CatalogVersionStatus = catalog['schemas']['CatalogVersionStatus'];
export type GlossaryTerm = platform['schemas']['GlossaryTerm'];
export type GlossaryTermPage = platform['schemas']['GlossaryTermPage'];

/** Paramètres de pagination par curseur (§9.4). */
export interface PageRequest {
  cursor?: string;
  limit?: number;
}
