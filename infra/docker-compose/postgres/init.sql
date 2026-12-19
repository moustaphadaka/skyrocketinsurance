-- Exécuté une seule fois, à la création du volume de données.
-- Base de Keycloak, séparée de la base applicative. Le rôle applicatif skyrocket_app, lui, est créé
-- par la première migration Flyway du backend.
create role keycloak login password 'keycloak';
create database keycloak owner keycloak;
