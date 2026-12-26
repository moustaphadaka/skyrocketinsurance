-- Canal préféré du client pour les messages de l'assureur (§8.7) : WhatsApp par défaut, SMS à défaut.
alter table party.party
    add column preferred_channel text not null default 'WHATSAPP' check (preferred_channel in ('WHATSAPP', 'SMS'));
