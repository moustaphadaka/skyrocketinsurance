import type { Templates } from '@skyrocket/api-client';
import { Button } from '@skyrocket/design-system';
import { useTranslation } from '@skyrocket/i18n/react';

/** Gabarits laissés à l'éditeur de définition : ce ne sont pas des transitions du circuit. */
const EDITOR_TEMPLATES = new Set(['updateDefinition']);

/** Transitions proposées par le serveur, dans son ordre ; un bouton par gabarit, rien de plus. */
export function transitionTemplates(templates: Templates): [string, Templates[string]][] {
  return Object.entries(templates).filter(([name]) => !EDITOR_TEMPLATES.has(name));
}

export function ActionsBar({ templates, onOpen }: { templates: Templates; onOpen: (name: string) => void }) {
  const { t } = useTranslation();
  const transitions = transitionTemplates(templates);
  if (transitions.length === 0) {
    return null;
  }
  return (
    <div role="group" aria-label={t('studio.version.actions')} className="studio-actions">
      {transitions.map(([name, template], index) => (
        <Button key={name} variant={index === 0 ? 'primary' : 'secondary'} onClick={() => onOpen(name)}>
          {template.title}
        </Button>
      ))}
    </div>
  );
}
