// Index des opérations d'un ou plusieurs contrats OpenAPI, par operationId : méthode, chemin, paramètres (les
// $ref locaux et les paramètres du chemin compris) et risque pour un agent IA (x-agent-risk).

const METHODS = ['get', 'put', 'post', 'delete', 'patch'];

function dereference(parameter, document) {
  if (!parameter?.$ref) return parameter;
  if (!parameter.$ref.startsWith('#/')) throw new Error(`référence externe non prise en charge : ${parameter.$ref}`);
  let current = document;
  for (const raw of parameter.$ref.slice(2).split('/')) {
    current = current?.[raw.replaceAll('~1', '/').replaceAll('~0', '~')];
  }
  if (!current) throw new Error(`référence introuvable : ${parameter.$ref}`);
  return dereference(current, document);
}

function key(parameter) {
  return `${parameter.in}:${parameter.in === 'header' ? parameter.name.toLowerCase() : parameter.name}`;
}

/** Map operationId → { operationId, method, path, parameters: [{ name, in, required }], risk }. */
export function indexOperations(openapi) {
  const documents = Array.isArray(openapi) ? openapi : [openapi];
  const index = new Map();
  for (const document of documents) {
    for (const [path, item] of Object.entries(document?.paths ?? {})) {
      const shared = (item.parameters ?? []).map((parameter) => dereference(parameter, document));
      for (const method of METHODS) {
        const operation = item[method];
        if (!operation?.operationId) continue;
        const parameters = new Map(shared.map((parameter) => [key(parameter), parameter]));
        for (const parameter of operation.parameters ?? []) {
          const resolved = dereference(parameter, document);
          parameters.set(key(resolved), resolved);
        }
        index.set(operation.operationId, {
          operationId: operation.operationId,
          method: method.toUpperCase(),
          path,
          parameters: [...parameters.values()].map(({ name, in: location, required }) => ({
            name,
            in: location,
            required: location === 'path' || required === true,
          })),
          risk: operation['x-agent-risk'],
        });
      }
    }
  }
  return index;
}

/** Nom de l'opération d'une étape, sans le préfixe de source ($sourceDescriptions.core.x ou core.x). */
export function operationName(operationId) {
  const parts = operationId.split('.');
  return parts[parts.length - 1];
}
