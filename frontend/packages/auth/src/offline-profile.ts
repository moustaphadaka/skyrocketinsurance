/**
 * Profil hors ligne (§8.5) : ce qu'il faut pour rouvrir le back-office sans réseau, à partir de la dernière session
 * en ligne de l'appareil. Aucun jeton n'y est gardé : hors ligne, aucune API n'est appelée, et le serveur revalide
 * tout ce qui est saisi au retour du réseau.
 */

/** Clé du localStorage. */
export const OFFLINE_PROFILE_KEY = 'skyrocket.offline.profile';

/** Durée de validité du profil après la dernière session en ligne. */
export const OFFLINE_PROFILE_LIFETIME_MS = 7 * 24 * 60 * 60 * 1000;

export interface OfflineProfile {
  /** Identifiant de l'utilisateur (sub du jeton). */
  sub: string;
  username: string;
  roles: string[];
  tenantId?: string;
  /** Date ISO de la dernière session en ligne. */
  savedAt: string;
}

function storage(): Storage | undefined {
  try {
    return globalThis.localStorage;
  } catch {
    return undefined;
  }
}

export function saveOfflineProfile(profile: OfflineProfile): void {
  storage()?.setItem(OFFLINE_PROFILE_KEY, JSON.stringify(profile));
}

export function clearOfflineProfile(): void {
  storage()?.removeItem(OFFLINE_PROFILE_KEY);
}

/** Le profil s'il a moins de 7 jours ; un profil périmé ou illisible est effacé. */
export function readOfflineProfile(now = Date.now()): OfflineProfile | undefined {
  const raw = storage()?.getItem(OFFLINE_PROFILE_KEY);
  if (!raw) {
    return undefined;
  }
  try {
    const profile = JSON.parse(raw) as Partial<OfflineProfile>;
    const savedAt = Date.parse(String(profile.savedAt));
    if (
      typeof profile.sub === 'string' &&
      profile.sub !== '' &&
      typeof profile.username === 'string' &&
      Array.isArray(profile.roles) &&
      !Number.isNaN(savedAt) &&
      now - savedAt <= OFFLINE_PROFILE_LIFETIME_MS
    ) {
      return {
        sub: profile.sub,
        username: profile.username,
        roles: profile.roles.filter((role): role is string => typeof role === 'string'),
        ...(typeof profile.tenantId === 'string' ? { tenantId: profile.tenantId } : {}),
        savedAt: new Date(savedAt).toISOString(),
      };
    }
  } catch {
    // Illisible : effacé ci-dessous.
  }
  clearOfflineProfile();
  return undefined;
}
