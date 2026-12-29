// Expressions d'exécution Arazzo 1.0 (§4.8) prises en charge par l'exécuteur de SkyRocket :
// $inputs.<chemin>, $steps.<étape>.outputs.<nom>[#/pointeur], $statusCode, $response.header.<nom>,
// $response.body[#/pointeur]. Une valeur absente vaut undefined ; une autre expression est refusée.

const EMBEDDED = /\{(\$[^{}]+)\}/g;

/** Valeur désignée par un pointeur JSON (RFC 6901) dans `value`, ou undefined. */
export function pointer(value, path) {
  if (path === '' || path === undefined) return value;
  if (!path.startsWith('/')) throw new Error(`pointeur JSON invalide : ${path}`);
  let current = value;
  for (const raw of path.slice(1).split('/')) {
    const token = raw.replaceAll('~1', '/').replaceAll('~0', '~');
    if (current === null || typeof current !== 'object' || !Object.hasOwn(current, token)) return undefined;
    current = current[token];
  }
  return current;
}

function dotted(value, names) {
  let current = value;
  for (const name of names) {
    if (current === null || typeof current !== 'object' || !Object.hasOwn(current, name)) return undefined;
    current = current[name];
  }
  return current;
}

function unsupported(expression) {
  return new Error(`expression non prise en charge : ${expression}`);
}

/** Évalue une expression d'exécution entière (qui commence par $) dans le contexte d'une étape. */
export function evaluate(expression, context) {
  const hash = expression.indexOf('#');
  const head = hash < 0 ? expression : expression.slice(0, hash);
  const fragment = hash < 0 ? undefined : expression.slice(hash + 1);
  const parts = head.split('.');
  switch (parts[0]) {
    case '$statusCode':
      if (parts.length !== 1 || fragment !== undefined) throw unsupported(expression);
      return context.statusCode;
    case '$inputs':
      if (parts.length < 2 || fragment !== undefined) throw unsupported(expression);
      return dotted(context.inputs ?? {}, parts.slice(1));
    case '$steps': {
      if (parts.length !== 4 || parts[2] !== 'outputs') throw unsupported(expression);
      const output = context.steps?.[parts[1]]?.outputs?.[parts[3]];
      return pointer(output, fragment);
    }
    case '$response': {
      if (parts[1] === 'body' && parts.length === 2) return pointer(context.response?.body, fragment);
      if (parts[1] === 'header' && parts.length === 3 && fragment === undefined) {
        return context.response?.headers?.[parts[2].toLowerCase()];
      }
      throw unsupported(expression);
    }
    default:
      throw unsupported(expression);
  }
}

/**
 * Résout une valeur d'étape : une chaîne qui est une expression entière donne sa valeur ; une chaîne qui en
 * contient entre accolades ({$…}) les remplace par leur texte ; objets et tableaux sont résolus récursivement.
 */
export function resolveValue(value, context) {
  if (typeof value === 'string') {
    if (value.startsWith('$')) return evaluate(value, context);
    if (!value.includes('{$')) return value;
    return value.replace(EMBEDDED, (_, expression) => {
      const resolved = evaluate(expression, context);
      return resolved === undefined || resolved === null ? '' : String(resolved);
    });
  }
  if (Array.isArray(value)) return value.map((item) => resolveValue(item, context));
  if (value !== null && typeof value === 'object') {
    return Object.fromEntries(Object.entries(value).map(([key, item]) => [key, resolveValue(item, context)]));
  }
  return value;
}
