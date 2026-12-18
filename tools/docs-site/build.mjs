#!/usr/bin/env node
// Génère le site statique du plan directeur (publié sur GitHub Pages).
//
//   npm run build            -> écrit le site dans <racine du dépôt>/_site
//   SITE_DIR=/tmp/site npm run build
//
// Le build échoue si un lien interne (#ancre) ou un renvoi « §N » ne correspond
// à aucune section du plan : le site publié ne contient jamais de lien cassé.

import { execFileSync } from 'node:child_process';
import { cp, mkdir, readFile, readdir, rm, stat, writeFile } from 'node:fs/promises';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

import GithubSlugger from 'github-slugger';
import hljs from 'highlight.js';
import MarkdownIt from 'markdown-it';

const here = path.dirname(fileURLToPath(import.meta.url));
const repoRoot = path.resolve(here, '..', '..');
const sourceRel = 'docs/PLAN-DIRECTEUR.md';
const sourcePath = path.join(repoRoot, sourceRel);
const outDir = path.resolve(process.env.SITE_DIR ?? path.join(repoRoot, '_site'));

const escapeHtml = (value) =>
  String(value)
    .replaceAll('&', '&amp;')
    .replaceAll('<', '&lt;')
    .replaceAll('>', '&gt;')
    .replaceAll('"', '&quot;');

// ---------------------------------------------------------------------------
// Informations de version (GitHub Actions, sinon dépôt Git local)
// ---------------------------------------------------------------------------

function git(args) {
  try {
    return execFileSync('git', args, { cwd: repoRoot, encoding: 'utf8', stdio: ['ignore', 'pipe', 'ignore'] }).trim();
  } catch {
    return '';
  }
}

function repositorySlug() {
  if (process.env.GITHUB_REPOSITORY) return process.env.GITHUB_REPOSITORY;
  const match = git(['remote', 'get-url', 'origin']).match(/([^/:]+)\/([^/]+?)(?:\.git)?\/?$/);
  return match ? `${match[1]}/${match[2]}` : '';
}

const build = {
  sha: process.env.GITHUB_SHA || git(['rev-parse', 'HEAD']),
  repo: repositorySlug(),
  server: process.env.GITHUB_SERVER_URL || 'https://github.com',
  date: git(['log', '-1', '--format=%cI']) || new Date().toISOString(),
};
const repoUrl = build.repo ? `${build.server}/${build.repo}` : '';
const blobBase = repoUrl && build.sha ? `${repoUrl}/blob/${build.sha}` : '';

// ---------------------------------------------------------------------------
// Rendu Markdown (compatible GitHub : ancres, tableaux, blocs de code)
// ---------------------------------------------------------------------------

const md = new MarkdownIt({
  html: false,
  linkify: false,
  typographer: false,
  highlight(code, lang) {
    if (!lang || lang === 'text' || !hljs.getLanguage(lang)) return '';
    return hljs.highlight(code, { language: lang, ignoreIllegals: true }).value;
  },
});

// Identifiants de titres calculés comme sur GitHub, pour que les liens
// « [§9.9](#99-workflows-arazzo) » du Markdown fonctionnent aussi sur le site.
md.core.ruler.push('heading_ids', (state) => {
  const slugger = new GithubSlugger();
  const headings = [];
  const { tokens } = state;
  for (let i = 0; i < tokens.length; i += 1) {
    if (tokens[i].type !== 'heading_open') continue;
    const inline = tokens[i + 1];
    const text = inline.children
      .filter((child) => child.type === 'text' || child.type === 'code_inline')
      .map((child) => child.content)
      .join('');
    const id = slugger.slug(text);
    tokens[i].attrSet('id', id);
    headings.push({ level: Number(tokens[i].tag.slice(1)), id, text });
  }
  state.env.headings = headings;
});

md.renderer.rules.heading_close = (tokens, idx) => {
  const id = tokens[idx - 2].attrGet('id');
  const anchor = id
    ? `<a class="heading-anchor" href="#${escapeHtml(id)}" aria-label="Lien direct vers cette section">#</a>`
    : '';
  return `${anchor}</${tokens[idx].tag}>\n`;
};

// Diagrammes Mermaid : rendus dans le navigateur par assets/site.js.
const defaultFence = md.renderer.rules.fence;
md.renderer.rules.fence = (tokens, idx, options, env, self) => {
  const token = tokens[idx];
  const lang = token.info.trim().split(/\s+/)[0];
  if (lang === 'mermaid') {
    env.diagrams = (env.diagrams ?? 0) + 1;
    return `<figure class="diagram"><pre class="mermaid">${escapeHtml(token.content)}</pre></figure>\n`;
  }
  return defaultFence(tokens, idx, options, env, self);
};

// Tableaux larges : défilement horizontal plutôt que débordement.
md.renderer.rules.table_open = () => '<div class="table-wrap"><table>\n';
md.renderer.rules.table_close = () => '</table></div>\n';

// Liens : externes dans un nouvel onglet ; relatifs (fichiers du dépôt) vers GitHub.
const defaultLinkOpen =
  md.renderer.rules.link_open ?? ((tokens, idx, options, env, self) => self.renderToken(tokens, idx, options));
md.renderer.rules.link_open = (tokens, idx, options, env, self) => {
  const token = tokens[idx];
  const href = token.attrGet('href') ?? '';
  if (/^https?:\/\//i.test(href)) {
    token.attrSet('target', '_blank');
    token.attrSet('rel', 'noopener noreferrer');
  } else if (href && !href.startsWith('#') && !/^[a-z][a-z0-9+.-]*:/i.test(href) && blobBase) {
    const target = path.posix.normalize(path.posix.join(path.posix.dirname(sourceRel), href));
    token.attrSet('href', `${blobBase}/${target}`);
  }
  return defaultLinkOpen(tokens, idx, options, env, self);
};

// ---------------------------------------------------------------------------
// Contrôles de cohérence
// ---------------------------------------------------------------------------

function checkLinks(html, headings) {
  const ids = new Set(headings.map((h) => h.id));
  const broken = new Set();
  for (const [, raw] of html.matchAll(/href="#([^"]*)"/g)) {
    const target = decodeURIComponent(raw.replaceAll('&amp;', '&'));
    if (!ids.has(target)) broken.add(target);
  }
  return [...broken];
}

function checkSectionReferences(markdown, headings) {
  const withoutCode = markdown.replace(/```[\s\S]*?```/g, '');
  const numbered = new Set(
    headings.map((h) => h.text.match(/^(\d+(?:\.\d+)?)[\s.]/)?.[1]).filter(Boolean),
  );
  const missing = new Set();
  for (const [, ref] of withoutCode.matchAll(/§(\d+(?:\.\d+)?)/g)) {
    if (!numbered.has(ref)) missing.add(`§${ref}`);
  }
  return [...missing];
}

// ---------------------------------------------------------------------------
// Gabarit HTML
// ---------------------------------------------------------------------------

function renderToc(headings) {
  const entries = headings.filter((h) => (h.level === 2 || h.level === 3) && h.text !== 'Sommaire');
  let html = '<ul class="toc">';
  let inSection = false;
  let inSub = false;
  for (const h of entries) {
    const link = `<a href="#${escapeHtml(h.id)}">${escapeHtml(h.text)}</a>`;
    if (h.level === 2) {
      if (inSub) html += '</ul>';
      if (inSection) html += '</li>';
      html += `<li class="toc-h2">${link}`;
      inSection = true;
      inSub = false;
    } else if (inSection) {
      if (!inSub) html += '<ul class="toc-sub">';
      html += `<li class="toc-h3">${link}</li>`;
      inSub = true;
    }
  }
  if (inSub) html += '</ul>';
  if (inSection) html += '</li>';
  return `${html}</ul>`;
}

function headerField(markdown, label) {
  const match = markdown.match(new RegExp(`^\\|\\s*${label}\\s*\\|\\s*(.+?)\\s*\\|\\s*$`, 'm'));
  return match ? match[1].replace(/\*\*/g, '') : '';
}

function formatDate(iso) {
  try {
    return new Intl.DateTimeFormat('fr-FR', { dateStyle: 'long', timeZone: 'UTC' }).format(new Date(iso));
  } catch {
    return iso.slice(0, 10);
  }
}

function page({ title, description, versionLine, toc, content }) {
  const favicon = `data:image/svg+xml,${encodeURIComponent(
    "<svg xmlns='http://www.w3.org/2000/svg' viewBox='0 0 100 100'><text y='.9em' font-size='90'>🚀</text></svg>",
  )}`;
  const sourceLink = blobBase ? `${blobBase}/${sourceRel}` : '';
  const shortSha = build.sha ? build.sha.slice(0, 7) : '';
  const commitLink = repoUrl && build.sha ? `${repoUrl}/commit/${build.sha}` : '';
  const footerVersion = shortSha
    ? `à partir du commit ${commitLink ? `<a href="${escapeHtml(commitLink)}" target="_blank" rel="noopener noreferrer">${shortSha}</a>` : shortSha} du ${escapeHtml(formatDate(build.date))}`
    : `le ${escapeHtml(formatDate(build.date))}`;

  return `<!DOCTYPE html>
<html lang="fr">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>${escapeHtml(title)}</title>
<meta name="description" content="${escapeHtml(description)}">
<meta name="color-scheme" content="light dark">
<meta property="og:type" content="article">
<meta property="og:title" content="${escapeHtml(title)}">
<meta property="og:description" content="${escapeHtml(description)}">
<link rel="icon" href="${favicon}">
<link rel="stylesheet" href="assets/site.css">
<script>
  document.documentElement.classList.add('js');
  try { var theme = localStorage.getItem('theme'); if (theme) document.documentElement.dataset.theme = theme; } catch (e) {}
</script>
<script type="module" src="assets/site.js"></script>
</head>
<body>
<a class="skip-link" href="#contenu">Aller au contenu</a>
<header class="topbar">
  <button class="button toc-toggle" type="button" aria-controls="sommaire" aria-expanded="false"><svg width="16" height="16" viewBox="0 0 16 16" aria-hidden="true"><path d="M2 3.5h12M2 8h12M2 12.5h12" stroke="currentColor" stroke-width="1.6" stroke-linecap="round"/></svg>Sommaire</button>
  <div class="brand"><span class="brand-name">SkyRocket Insurance</span><span class="brand-doc">Plan directeur</span></div>
  ${versionLine ? `<span class="topbar-meta">${escapeHtml(versionLine)}</span>` : ''}
  <nav class="topbar-actions" aria-label="Actions">
    ${sourceLink ? `<a class="button" href="${escapeHtml(sourceLink)}" target="_blank" rel="noopener noreferrer">Source sur GitHub</a>` : ''}
    <a class="button" href="PLAN-DIRECTEUR.md" download>Markdown</a>
    <button class="button" type="button" data-action="print">Imprimer</button>
    <button class="button icon" type="button" data-action="theme" aria-label="Basculer entre thème clair et sombre" title="Thème clair ou sombre"><svg width="16" height="16" viewBox="0 0 16 16" aria-hidden="true"><circle cx="8" cy="8" r="6.25" fill="none" stroke="currentColor" stroke-width="1.5"/><path d="M8 1.75a6.25 6.25 0 0 1 0 12.5z" fill="currentColor"/></svg></button>
  </nav>
</header>
<div class="layout">
  <nav id="sommaire" class="sidebar" aria-label="Sommaire du plan">
    <input class="toc-filter" type="search" placeholder="Filtrer le sommaire…" aria-label="Filtrer le sommaire">
    ${toc}
  </nav>
  <main id="contenu" class="content" tabindex="-1">
${content}
    <footer class="page-footer">
      <p>Page générée automatiquement depuis <code>${escapeHtml(sourceRel)}</code> ${footerVersion}.</p>
    </footer>
  </main>
</div>
<a class="back-to-top" href="#contenu" aria-label="Revenir en haut de la page">↑</a>
</body>
</html>
`;
}

// ---------------------------------------------------------------------------
// Construction
// ---------------------------------------------------------------------------

async function copyMermaid(targetDir) {
  // Version ESM découpée : seul le code des types de diagrammes utilisés est chargé.
  const dist = path.dirname(fileURLToPath(import.meta.resolve('mermaid')));
  await mkdir(path.join(targetDir, 'chunks', 'mermaid.esm.min'), { recursive: true });
  await cp(path.join(dist, 'mermaid.esm.min.mjs'), path.join(targetDir, 'mermaid.esm.min.mjs'));
  const chunkDir = path.join(dist, 'chunks', 'mermaid.esm.min');
  for (const file of await readdir(chunkDir)) {
    if (file.endsWith('.mjs')) {
      await cp(path.join(chunkDir, file), path.join(targetDir, 'chunks', 'mermaid.esm.min', file));
    }
  }
}

async function main() {
  const markdown = await readFile(sourcePath, 'utf8');
  const env = {};
  const content = md.render(markdown, env);
  const headings = env.headings ?? [];

  const brokenLinks = checkLinks(content, headings);
  const missingSections = checkSectionReferences(markdown, headings);
  if (brokenLinks.length || missingSections.length) {
    for (const link of brokenLinks) console.error(`Lien interne sans section correspondante : #${link}`);
    for (const ref of missingSections) console.error(`Renvoi vers une section inexistante : ${ref}`);
    process.exit(1);
  }

  const h1 = headings.find((h) => h.level === 1)?.text ?? 'Plan directeur';
  const version = headerField(markdown, 'Version').split(/\s+[—-]\s+/)[0];
  const date = headerField(markdown, 'Date');
  const versionLine = [version && `Version ${version}`, date].filter(Boolean).join(' · ');

  const html = page({
    title: h1,
    description:
      "Plan directeur de la plateforme IARD SkyRocket Insurance : usine à produits, souscription, contrats, sinistres, IA documentaire et APIs agent-ready, pour la Guinée, le Sénégal et la Côte d'Ivoire.",
    versionLine,
    toc: renderToc(headings),
    content,
  });

  await rm(outDir, { recursive: true, force: true });
  await mkdir(path.join(outDir, 'assets'), { recursive: true });
  await writeFile(path.join(outDir, 'index.html'), html);
  await cp(path.join(here, 'assets'), path.join(outDir, 'assets'), { recursive: true });
  await copyMermaid(path.join(outDir, 'assets', 'mermaid'));
  await writeFile(path.join(outDir, 'PLAN-DIRECTEUR.md'), markdown);

  const { size } = await stat(path.join(outDir, 'index.html'));
  console.log(
    `Site généré dans ${path.relative(process.cwd(), outDir) || '.'} : ${headings.length} titres, ` +
      `${env.diagrams ?? 0} diagrammes, index.html ${(size / 1024).toFixed(0)} Ko` +
      (build.sha ? `, commit ${build.sha.slice(0, 7)}` : ''),
  );
}

await main();
