#!/usr/bin/env bash
# Test de fumée de l'environnement local : Keycloak émet un jeton portant le locataire, et le
# backend (profil dev) sert le catalogue de ce locataire et l'atelier à l'assureur porteur.
# Prérequis : curl et jq.
#
#   docker compose -f infra/docker-compose/compose.yaml up -d
#   (cd backend && ./mvnw -pl core-platform spring-boot:run -Dspring-boot.run.profiles=dev)
#   bash infra/docker-compose/smoke-test.sh
set -euo pipefail

KEYCLOAK_URL="${KEYCLOAK_URL:-http://localhost:8180}"
API_URL="${API_URL:-http://localhost:8080}"
REALM="${REALM:-skyrocket}"

fail() {
  echo "smoke test ÉCHEC : $*" >&2
  exit 1
}

step() {
  echo "• $*"
}

step "découverte OIDC du realm ${REALM}"
issuer=$(curl -fsS "${KEYCLOAK_URL}/realms/${REALM}/.well-known/openid-configuration" | jq -r .issuer) \
  || fail "Keycloak ne répond pas sur ${KEYCLOAK_URL}"
[[ "${issuer}" == "${KEYCLOAK_URL}/realms/${REALM}" ]] || fail "émetteur inattendu : ${issuer}"

step "jeton de l'utilisateur agent (client skyrocket-dev-cli)"
token=$(curl -fsS "${KEYCLOAK_URL}/realms/${REALM}/protocol/openid-connect/token" \
  -d grant_type=password -d client_id=skyrocket-dev-cli -d username=agent -d password=skyrocket \
  | jq -r .access_token) || fail "jeton refusé pour agent"
[[ -n "${token}" && "${token}" != "null" ]] || fail "réponse sans access_token"

step "catalogue du locataire de développement"
body=$(curl -fsS -H "Authorization: Bearer ${token}" "${API_URL}/api/v1/catalog/products") \
  || fail "le backend ne sert pas le catalogue sur ${API_URL}"
count=$(jq '.items | length' <<<"${body}")
[[ "${count}" == "3" ]] || fail "3 produits attendus, ${count} reçus : ${body}"

step "jeton de l'assureur porteur (rôle RISK_CARRIER)"
carrier=$(curl -fsS "${KEYCLOAK_URL}/realms/${REALM}/protocol/openid-connect/token" \
  -d grant_type=password -d client_id=skyrocket-dev-cli -d username=porteur -d password=skyrocket \
  | jq -r .access_token) || fail "jeton refusé pour porteur"
[[ -n "${carrier}" && "${carrier}" != "null" ]] || fail "réponse sans access_token pour porteur"

step "atelier des produits lu par le porteur"
status=$(curl -s -o /dev/null -w '%{http_code}' -H "Authorization: Bearer ${carrier}" "${API_URL}/api/v1/product-studio/versions")
[[ "${status}" == "200" ]] || fail "200 attendu pour le porteur sur l'atelier, ${status} reçu"

step "catalogue sans jeton"
status=$(curl -s -o /dev/null -w '%{http_code}' "${API_URL}/api/v1/catalog/products")
[[ "${status}" == "401" ]] || fail "401 attendu sans jeton, ${status} reçu"

echo "smoke test OK"
