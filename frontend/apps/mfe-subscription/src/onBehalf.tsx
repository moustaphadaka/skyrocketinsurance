import type { OnBehalf, QuoteWithEtag } from '@skyrocket/api-client';
import { Button, OnBehalfDialog } from '@skyrocket/design-system';
import { useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { problemOf } from './format';

/** Page de l'administration où l'administrateur définit son code de validation (ADR-0049). */
export const CODE_PAGE = '/administration/code-de-validation';

/** Action faite au nom d'une autre personne : titre de la fenêtre, personne remplacée, envoi avec motif et code. */
export interface OnBehalfRequest {
  title: string;
  actingFor: string;
  run: (onBehalf: OnBehalf) => Promise<unknown>;
}

/**
 * Fenêtre « au nom de » de l'action en attente : elle se ferme quand l'action réussit ; un échec reste affiché dans
 * la fenêtre, qui vide le code.
 */
export function OnBehalfStep({ request, onClose }: { request: OnBehalfRequest | null; onClose: () => void }) {
  if (!request) {
    return null;
  }
  return (
    <OnBehalfDialog
      title={request.title}
      actingFor={request.actingFor}
      codePageHref={CODE_PAGE}
      onClose={onClose}
      onConfirm={async (onBehalf) => {
        await request.run(onBehalf);
        onClose();
      }}
    />
  );
}

/** Bouton secondaire « … au nom de … », à côté du bouton normal : il ouvre directement la fenêtre. */
export function OnBehalfButton({
  label,
  disabled,
  request,
}: {
  label: string;
  disabled?: boolean | undefined;
  request: OnBehalfRequest;
}) {
  const [open, setOpen] = useState(false);
  return (
    <>
      <Button variant="secondary" disabled={disabled} onClick={() => setOpen(true)}>
        {label}
      </Button>
      <OnBehalfStep request={open ? request : null} onClose={() => setOpen(false)} />
    </>
  );
}

/**
 * Lance une action au nom de sur un devis : le devis renvoyé est gardé et la liste relue ; un conflit ou un devis
 * modifié ailleurs (409, 412) fait relire le devis. L'erreur est rendue à la fenêtre, qui l'affiche.
 */
export function useQuoteOnBehalf(quoteId: string) {
  const queryClient = useQueryClient();
  return async (action: () => Promise<QuoteWithEtag>): Promise<void> => {
    try {
      const saved = await action();
      queryClient.setQueryData(['quote', quoteId], saved);
      void queryClient.invalidateQueries({ queryKey: ['quotes'] });
    } catch (error) {
      const status = problemOf(error)?.status;
      if (status === 409 || status === 412) {
        void queryClient.invalidateQueries({ queryKey: ['quote', quoteId] });
      }
      throw error;
    }
  };
}
