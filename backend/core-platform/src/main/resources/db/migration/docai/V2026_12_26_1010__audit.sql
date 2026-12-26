-- Audit par échantillonnage des validations automatiques (§7.8) : pièce tirée (SAMPLED), puis confirmée ou infirmée
-- par un agent habilité ; audit garde le motif, l'auteur, la date et si le contrat était déjà émis.
alter table docai.piece add column audit_status text check (audit_status in ('SAMPLED', 'CONFIRMED', 'OVERTURNED'));
alter table docai.piece add column audit jsonb;
create index piece_audit on docai.piece (tenant_id, decided_at) where audit_status = 'SAMPLED';
