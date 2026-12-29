// Exécuteur des workflows Arazzo de SkyRocket (ADR-0044) : il enchaîne les étapes d'un workflow contre l'API du
// cœur, avec le jeton de l'appelant. Pour chaque étape : paramètres et corps résolus, clé d'idempotence tirée une
// fois par étape quand l'opération déclare l'en-tête Idempotency-Key (gardée pour les reprises), critères de
// succès, actions d'échec « retry » (bornées par retryLimit) et « end ». Un échec lève WorkflowError avec l'étape,
// le statut HTTP et le problème RFC 9457 du cœur ; il n'y a jamais de succès silencieux.
import { randomUUID } from 'node:crypto';

import { meets } from './criteria.mjs';
import { evaluate, resolveValue } from './expressions.mjs';
import { indexOperations, operationName } from './operations.mjs';

/** Échec d'un workflow : étape, statut HTTP et problème RFC 9457 éventuels. */
export class WorkflowError extends Error {
  constructor(message, { workflowId, stepId, status, problem } = {}) {
    super(message);
    this.name = 'WorkflowError';
    Object.assign(this, { workflowId, stepId, status, problem });
  }
}

function wait(seconds) {
  return new Promise((resolve) => setTimeout(resolve, seconds * 1000));
}

function isProblem(response) {
  return response.status >= 400 && response.body !== null && typeof response.body === 'object';
}

function failure(workflowId, step, response, reason) {
  const problem = isProblem(response) ? response.body : undefined;
  const detail = problem?.detail ?? problem?.title ?? reason;
  return new WorkflowError(`workflow ${workflowId}, étape ${step.stepId} : HTTP ${response.status} — ${detail}`, {
    workflowId,
    stepId: step.stepId,
    status: response.status,
    problem,
  });
}

function declares(operation, location, name) {
  return operation.parameters.some(
    (parameter) => parameter.in === location && parameter.name.toLowerCase() === name.toLowerCase(),
  );
}

function request(operation, step, context, { baseUrl, token, language, idempotencyKey }) {
  let path = operation.path;
  const query = new URLSearchParams();
  const headers = { Accept: 'application/json, application/problem+json' };
  if (token) headers.Authorization = `Bearer ${token}`;
  if (declares(operation, 'header', 'Accept-Language')) headers['Accept-Language'] = language;
  if (declares(operation, 'header', 'Idempotency-Key')) headers['Idempotency-Key'] = idempotencyKey;
  for (const parameter of step.parameters ?? []) {
    const location =
      parameter.in ?? operation.parameters.find((candidate) => candidate.name === parameter.name)?.in;
    const value = resolveValue(parameter.value, context);
    if (location === 'path') {
      if (value === undefined || value === null || value === '') {
        throw new WorkflowError(`étape ${step.stepId} : paramètre sans valeur : ${parameter.name} (path)`, {
          stepId: step.stepId,
        });
      }
      path = path.replace(`{${parameter.name}}`, encodeURIComponent(String(value)));
    } else if (value === undefined || value === null) {
      continue;
    } else if (location === 'query') {
      query.append(parameter.name, String(value));
    } else if (location === 'header') {
      headers[parameter.name] = String(value);
    } else {
      throw new WorkflowError(`étape ${step.stepId} : paramètre ${parameter.name} sans emplacement connu`, {
        stepId: step.stepId,
      });
    }
  }
  let body;
  if (step.requestBody) {
    const contentType = step.requestBody.contentType ?? 'application/json';
    if (!contentType.includes('json')) {
      throw new WorkflowError(`étape ${step.stepId} : corps ${contentType} non pris en charge`, { stepId: step.stepId });
    }
    headers['Content-Type'] = contentType;
    body = JSON.stringify(resolveValue(step.requestBody.payload, context));
  }
  const search = query.toString();
  return { url: `${baseUrl}${path}${search ? `?${search}` : ''}`, init: { method: operation.method, headers, body } };
}

async function send(fetchImpl, { url, init }) {
  const response = await fetchImpl(url, init);
  const text = await response.text();
  const type = response.headers.get('content-type') ?? '';
  return {
    status: response.status,
    headers: Object.fromEntries([...response.headers.entries()].map(([name, value]) => [name.toLowerCase(), value])),
    body: text && type.includes('json') ? JSON.parse(text) : text || undefined,
  };
}

function checkInputs(workflow, inputs) {
  for (const name of workflow.inputs?.required ?? []) {
    if (inputs[name] === undefined || inputs[name] === null || inputs[name] === '') {
      throw new WorkflowError(`workflow ${workflow.workflowId} : entrée obligatoire absente : ${name}`, {
        workflowId: workflow.workflowId,
      });
    }
  }
}

function matchingAction(actions, context) {
  return (actions ?? []).find((action) => (action.criteria ?? []).every((criterion) => meets(criterion, context)));
}

/**
 * Exécute le workflow `workflowId` du document Arazzo et rend ses sorties, ainsi que le statut et les sorties de
 * chaque étape. Options : inputs, openapi (contrat(s) où trouver les opérations), baseUrl, token (jeton de
 * l'appelant), fetch, log ({ workflowId, stepId, status, attempt }), sleep (secondes), language.
 */
export async function runWorkflow(document, workflowId, options) {
  const {
    inputs = {},
    openapi,
    baseUrl,
    token,
    fetch: fetchImpl = globalThis.fetch,
    log = () => {},
    sleep = wait,
    language = 'fr',
  } = options;
  const workflow = (document.workflows ?? []).find((candidate) => candidate.workflowId === workflowId);
  if (!workflow) throw new WorkflowError(`workflow inconnu : ${workflowId}`, { workflowId });
  checkInputs(workflow, inputs);
  const operations = indexOperations(openapi);
  const steps = {};

  for (const step of workflow.steps) {
    if (!step.operationId) {
      throw new WorkflowError(`workflow ${workflowId}, étape ${step.stepId} : seules les étapes d'opération sont prises en charge`, {
        workflowId,
        stepId: step.stepId,
      });
    }
    const operation = operations.get(operationName(step.operationId));
    if (!operation) {
      throw new WorkflowError(`workflow ${workflowId}, étape ${step.stepId} : opération inconnue : ${step.operationId}`, {
        workflowId,
        stepId: step.stepId,
      });
    }
    const idempotencyKey = randomUUID();
    let ended = false;
    for (let attempt = 1; ; attempt += 1) {
      const context = { inputs, steps };
      const response = await send(fetchImpl, request(operation, step, context, { baseUrl, token, language, idempotencyKey }));
      const stepContext = { inputs, steps, statusCode: response.status, response };
      log({ workflowId, stepId: step.stepId, status: response.status, attempt });
      const criteria = step.successCriteria ?? [{ condition: '$statusCode >= 200 && $statusCode < 300' }];
      const unmet = criteria.find((criterion) => !meets(criterion, stepContext));
      if (!unmet) {
        const outputs = Object.fromEntries(
          Object.entries(step.outputs ?? {}).map(([name, expression]) => [name, evaluate(expression, stepContext)]),
        );
        steps[step.stepId] = { status: response.status, outputs };
        const onSuccess = matchingAction(step.onSuccess, stepContext);
        if (onSuccess?.type === 'goto') {
          throw new WorkflowError(`workflow ${workflowId}, étape ${step.stepId} : action goto non prise en charge`, {
            workflowId,
            stepId: step.stepId,
          });
        }
        ended = onSuccess?.type === 'end';
        break;
      }
      const reason = `critère non tenu : ${unmet.condition}`;
      const action = matchingAction(step.onFailure, stepContext);
      if (action?.type === 'retry' && !action.stepId && !action.workflowId && attempt <= (action.retryLimit ?? 0)) {
        await sleep(action.retryAfter ?? 0);
        continue;
      }
      if (action?.type === 'goto' || (action?.type === 'retry' && (action.stepId || action.workflowId))) {
        throw new WorkflowError(`workflow ${workflowId}, étape ${step.stepId} : action ${action.name} non prise en charge`, {
          workflowId,
          stepId: step.stepId,
        });
      }
      throw failure(workflowId, step, response, reason);
    }
    if (ended) break;
  }

  const context = { inputs, steps };
  const outputs = Object.fromEntries(
    Object.entries(workflow.outputs ?? {}).map(([name, expression]) => [name, evaluate(expression, context)]),
  );
  return { outputs, steps };
}
