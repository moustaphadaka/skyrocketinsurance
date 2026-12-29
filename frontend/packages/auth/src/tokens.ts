/** Rôle métier : en majuscules (PRODUCT_DESIGNER…), à la différence des rôles techniques de Keycloak. */
const BUSINESS_ROLE = /^[A-Z][A-Z_]*$/;

/**
 * Rôles métier du realm portés par un jeton d'accès Keycloak (realm_access.roles). Lecture seule, pour
 * adapter l'interface : le jeton n'est pas vérifié ici, l'API reste seule juge des autorisations.
 */
export function rolesFromAccessToken(accessToken: string): string[] {
  const payload = accessToken.split('.')[1];
  if (!payload) {
    return [];
  }
  try {
    const base64 = payload.replace(/-/g, '+').replace(/_/g, '/');
    const bytes = Uint8Array.from(atob(base64), (char) => char.charCodeAt(0));
    const claims = JSON.parse(new TextDecoder().decode(bytes)) as { realm_access?: { roles?: unknown } };
    const roles = claims.realm_access?.roles;
    return Array.isArray(roles) ? roles.filter((role): role is string => typeof role === 'string' && BUSINESS_ROLE.test(role)) : [];
  } catch {
    return [];
  }
}

/** Locataire porté par le jeton d'accès (revendication tenant_id), s'il est lisible. */
export function tenantFromAccessToken(accessToken: string): string | undefined {
  const payload = accessToken.split('.')[1];
  if (!payload) {
    return undefined;
  }
  try {
    const base64 = payload.replace(/-/g, '+').replace(/_/g, '/');
    const bytes = Uint8Array.from(atob(base64), (char) => char.charCodeAt(0));
    const claims = JSON.parse(new TextDecoder().decode(bytes)) as { tenant_id?: unknown };
    return typeof claims.tenant_id === 'string' ? claims.tenant_id : undefined;
  } catch {
    return undefined;
  }
}
