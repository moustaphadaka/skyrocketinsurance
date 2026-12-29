// Contrôle statique d'un document Arazzo face aux contrats OpenAPI : chaque operationId existe, aucune étape ne
// dépasse le risque déclaré du workflow (x-agent-risk), les paramètres obligatoires sont fournis (sauf ceux que
// l'exécuteur ajoute : Idempotency-Key, Accept-Language), aucun paramètre inconnu, et les workflows appelés ou
// annoncés (x-mcp-prompt.then) existent.
import { indexOperations, operationName } from './operations.mjs';

const RISK_RANK = { read: 0, low: 1, high: 2, critical: 3 };
const SUPPLIED = new Set(['header:idempotency-key', 'header:accept-language']);

function parameterKey(location, name) {
  return `${location}:${location === 'header' ? name.toLowerCase() : name}`;
}

function checkStep(workflow, step, operations, workflowIds) {
  const findings = [];
  const finding = (message) => findings.push({ workflowId: workflow.workflowId, stepId: step.stepId, message });
  if (step.workflowId) {
    if (!workflowIds.has(step.workflowId)) finding(`workflow appelé inconnu : ${step.workflowId}`);
    return findings;
  }
  if (!step.operationId) return findings;
  const operation = operations.get(operationName(step.operationId));
  if (!operation) {
    finding(`opération inconnue des contrats : ${step.operationId}`);
    return findings;
  }
  const declared = workflow['x-agent-risk'];
  if (operation.risk && declared && RISK_RANK[operation.risk] > RISK_RANK[declared]) {
    finding(`risque ${operation.risk} au-dessus du x-agent-risk ${declared} du workflow`);
  }
  const given = new Set();
  const names = new Set();
  for (const parameter of step.parameters ?? []) {
    names.add(parameter.name);
    if (parameter.in) given.add(parameterKey(parameter.in, parameter.name));
  }
  for (const parameter of operation.parameters) {
    const key = parameterKey(parameter.in, parameter.name);
    if (parameter.required && !SUPPLIED.has(key) && !given.has(key) && !names.has(parameter.name)) {
      finding(`paramètre obligatoire absent : ${parameter.name} (${parameter.in})`);
    }
  }
  const known = new Set(operation.parameters.map((parameter) => parameterKey(parameter.in, parameter.name)));
  const knownNames = new Set(operation.parameters.map((parameter) => parameter.name));
  for (const parameter of step.parameters ?? []) {
    const ok = parameter.in ? known.has(parameterKey(parameter.in, parameter.name)) : knownNames.has(parameter.name);
    if (!ok) finding(`paramètre inconnu de ${operation.operationId} : ${parameter.name} (${parameter.in ?? '?'})`);
  }
  return findings;
}

/** Alertes du document face au(x) contrat(s) : [{ workflowId, stepId?, message }], vide si tout est cohérent. */
export function checkDocument(document, openapi) {
  const operations = indexOperations(openapi);
  const workflows = document.workflows ?? [];
  const workflowIds = new Set(workflows.map((workflow) => workflow.workflowId));
  const findings = [];
  for (const workflow of workflows) {
    for (const next of workflow['x-mcp-prompt']?.then ?? []) {
      if (!workflowIds.has(next)) {
        findings.push({ workflowId: workflow.workflowId, message: `x-mcp-prompt.then : workflow inconnu ${next}` });
      }
    }
    for (const step of workflow.steps ?? []) {
      findings.push(...checkStep(workflow, step, operations, workflowIds));
    }
  }
  return findings;
}
