-- Devis saisi hors ligne (§8.5) : heure d'enregistrement du brouillon sur l'appareil, revalidée par le serveur.
alter table quote.quote add column captured_offline_at timestamptz;

comment on column quote.quote.captured_offline_at is
    'Heure à laquelle le brouillon a été enregistré hors ligne sur l''appareil ; null pour une saisie en ligne.';
