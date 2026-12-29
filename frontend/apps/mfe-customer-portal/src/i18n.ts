import { commonResources, createI18n, type Locale, type Resources } from '@skyrocket/i18n';

const portalResources = {
  fr: {
    portal: {
      title: 'Espace client',
      unknownTenant: 'Cet espace client n’existe pas. Vérifiez l’adresse reçue de votre assureur.',
      unavailable: 'L’espace client est momentanément indisponible.',
      notFound: 'Page introuvable.',
      signOut: 'Se déconnecter',
    },
    signIn: {
      title: 'Connexion',
      intro: 'Recevez un code par SMS ou WhatsApp sur le numéro donné à votre assureur.',
      phone: 'Numéro de téléphone',
      phoneHint: 'Par exemple 621 00 00 00',
      request: 'Recevoir un code',
      requesting: 'Envoi…',
      sent: 'Si ce numéro est celui d’un client, un code vient d’y être envoyé.',
      code: 'Code reçu',
      trust: 'Faire confiance à cet appareil',
      trustHint: 'Vous resterez reconnu sur cet appareil pendant 90 jours. Ne cochez pas sur un appareil partagé.',
      submit: 'Se connecter',
      submitting: 'Connexion…',
      resend: 'Renvoyer le code',
      resendIn: 'Renvoyer le code (dans {{seconds}} s)',
      changePhone: 'Changer de numéro',
      reopening: 'Ouverture de votre session…',
      deviceRefused: 'Cet appareil n’est plus reconnu : connectez-vous avec un code.',
      errors: {
        phone: 'Numéro illisible : saisissez par exemple 621 00 00 00 ou +224 621 00 00 00.',
        code: 'Code incorrect ou expiré. Vérifiez le dernier code reçu.',
        expired: 'Ce code a expiré : demandez-en un nouveau.',
        tooManySeconds: 'Trop de demandes : réessayez dans {{count}} s.',
        tooManyMinutes: 'Trop de demandes : réessayez dans {{count}} min.',
        unavailable: 'L’envoi des codes est momentanément indisponible. Réessayez plus tard.',
        failed: 'La demande a échoué. Réessayez.',
      },
    },
    contracts: {
      title: 'Mes contrats',
    },
  },
  en: {
    portal: {
      title: 'Customer area',
      unknownTenant: 'This customer area does not exist. Check the address your insurer sent you.',
      unavailable: 'The customer area is temporarily unavailable.',
      notFound: 'Page not found.',
      signOut: 'Sign out',
    },
    signIn: {
      title: 'Sign in',
      intro: 'Receive a code by SMS or WhatsApp on the number you gave your insurer.',
      phone: 'Phone number',
      phoneHint: 'For example 621 00 00 00',
      request: 'Get a code',
      requesting: 'Sending…',
      sent: 'If this number belongs to a customer, a code has just been sent to it.',
      code: 'Code received',
      trust: 'Trust this device',
      trustHint: 'You will stay recognised on this device for 90 days. Do not tick on a shared device.',
      submit: 'Sign in',
      submitting: 'Signing in…',
      resend: 'Resend the code',
      resendIn: 'Resend the code (in {{seconds}} s)',
      changePhone: 'Change number',
      reopening: 'Opening your session…',
      deviceRefused: 'This device is no longer recognised: sign in with a code.',
      errors: {
        phone: 'Unreadable number: enter for example 621 00 00 00 or +224 621 00 00 00.',
        code: 'Wrong or expired code. Check the last code you received.',
        expired: 'This code has expired: ask for a new one.',
        tooManySeconds: 'Too many requests: try again in {{count}} s.',
        tooManyMinutes: 'Too many requests: try again in {{count}} min.',
        unavailable: 'Codes cannot be sent right now. Try again later.',
        failed: 'The request failed. Try again.',
      },
    },
    contracts: {
      title: 'My policies',
    },
  },
} satisfies Resources;

export function createPortalI18n(locale: Locale) {
  return createI18n(locale, {
    fr: { ...commonResources.fr, ...portalResources.fr },
    en: { ...commonResources.en, ...portalResources.en },
  });
}

const LOCALE_KEY = 'skyrocket.portal.locale';

/** Langue choisie sur ce navigateur ; le français par défaut (et non la langue du téléphone, souvent l'anglais). */
export function storedLocale(): Locale {
  return localStorage.getItem(LOCALE_KEY) === 'en' ? 'en' : 'fr';
}

export function storeLocale(locale: Locale) {
  localStorage.setItem(LOCALE_KEY, locale);
}
