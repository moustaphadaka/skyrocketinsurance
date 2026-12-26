-- Pièces du dossier de souscription (§7.2, ADR-0012) : le module document garde aussi les photos et scans déposés
-- (JPEG, PNG, PDF), pas seulement les PDF générés. Toujours en ajout seul, empreinte et taille vérifiées.
alter table document.document drop constraint document_media_type_check;
alter table document.document add constraint document_media_type_check
    check (media_type in ('application/pdf', 'image/jpeg', 'image/png'));
