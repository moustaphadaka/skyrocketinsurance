-- Questionnaire dynamique (§5.1, §5.2) : réponses du devis aux questions posées, et déclaration archivée à
-- l'émission (questions posées, libellés exacts en français et en anglais, réponses, portée contractuelle).
alter table quote.quote
    add column answers jsonb not null default '{}',
    add column declaration jsonb;

alter table quote.quote
    add constraint quote_answers_object check (jsonb_typeof(answers) = 'object'),
    add constraint quote_declaration_at_issue check (declaration is null or issued_at is not null);
