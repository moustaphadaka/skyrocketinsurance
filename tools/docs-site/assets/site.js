// Comportements du site du plan directeur : sommaire, thème, diagrammes.

const root = document.documentElement;
const darkScheme = window.matchMedia('(prefers-color-scheme: dark)');
const currentTheme = () => root.dataset.theme ?? (darkScheme.matches ? 'dark' : 'light');

const sidebar = document.getElementById('sommaire');
const tocToggle = document.querySelector('.toc-toggle');
const filterInput = sidebar?.querySelector('.toc-filter');

// --- Diagrammes Mermaid -----------------------------------------------------

const diagrams = [...document.querySelectorAll('pre.mermaid')];
for (const el of diagrams) el.dataset.source = el.textContent;

let mermaidModule;
let renderQueue = Promise.resolve();

function renderDiagrams() {
  if (!diagrams.length) return renderQueue;
  renderQueue = renderQueue.then(async () => {
    mermaidModule ??= import('./mermaid/mermaid.esm.min.mjs').then((module) => module.default);
    const mermaid = await mermaidModule;
    mermaid.initialize({
      startOnLoad: false,
      securityLevel: 'strict',
      theme: currentTheme() === 'dark' ? 'dark' : 'default',
      fontFamily: getComputedStyle(document.body).fontFamily,
    });
    for (const el of diagrams) {
      el.removeAttribute('data-processed');
      el.textContent = el.dataset.source;
    }
    try {
      await mermaid.run({ nodes: diagrams });
    } catch (error) {
      console.error('Rendu des diagrammes impossible', error);
    }
  });
  return renderQueue;
}

renderDiagrams();

// --- Thème clair / sombre ---------------------------------------------------

document.querySelector('[data-action="theme"]')?.addEventListener('click', () => {
  const next = currentTheme() === 'dark' ? 'light' : 'dark';
  root.dataset.theme = next;
  try {
    localStorage.setItem('theme', next);
  } catch {
    // stockage indisponible (navigation privée) : le choix vaut pour la page
  }
  renderDiagrams();
});

darkScheme.addEventListener('change', () => {
  if (!root.dataset.theme) renderDiagrams();
});

document.querySelector('[data-action="print"]')?.addEventListener('click', () => window.print());

// --- Sommaire mobile ----------------------------------------------------------

function setDrawer(open) {
  sidebar?.classList.toggle('open', open);
  tocToggle?.setAttribute('aria-expanded', String(open));
}

tocToggle?.addEventListener('click', () => setDrawer(!sidebar.classList.contains('open')));
sidebar?.addEventListener('click', (event) => {
  if (event.target.closest('a') && sidebar.classList.contains('open')) setDrawer(false);
});
document.addEventListener('keydown', (event) => {
  if (event.key === 'Escape' && sidebar?.classList.contains('open')) {
    setDrawer(false);
    tocToggle?.focus();
  }
});

// --- Filtre du sommaire -------------------------------------------------------

const normalize = (text) => text.normalize('NFD').replace(/\p{M}/gu, '').toLowerCase();

filterInput?.addEventListener('input', () => {
  const query = normalize(filterInput.value.trim());
  sidebar.classList.toggle('filtering', query.length > 0);
  for (const section of sidebar.querySelectorAll('.toc-h2')) {
    const sectionMatch = normalize(section.firstElementChild.textContent).includes(query);
    let childMatch = false;
    for (const item of section.querySelectorAll('.toc-h3')) {
      const match = normalize(item.textContent).includes(query);
      item.hidden = Boolean(query) && !match && !sectionMatch;
      childMatch ||= match;
    }
    section.hidden = Boolean(query) && !sectionMatch && !childMatch;
  }
});

// --- Section courante dans le sommaire ---------------------------------------

const tocLinks = new Map();
for (const link of sidebar?.querySelectorAll('a[href^="#"]') ?? []) {
  tocLinks.set(decodeURIComponent(link.getAttribute('href').slice(1)), link);
}
const headings = [...document.querySelectorAll('.content h2[id], .content h3[id]')].filter((h) => tocLinks.has(h.id));
const backToTop = document.querySelector('.back-to-top');
let activeLink;
let ticking = false;

function keepVisible(link) {
  const top = link.offsetTop;
  const bottom = top + link.offsetHeight;
  if (top < sidebar.scrollTop + 48 || bottom > sidebar.scrollTop + sidebar.clientHeight - 24) {
    sidebar.scrollTop = Math.max(0, top - sidebar.clientHeight / 3);
  }
}

function updateActive() {
  ticking = false;
  backToTop?.classList.toggle('visible', window.scrollY > 800);
  const offset = parseFloat(getComputedStyle(root).scrollPaddingTop) || 72;
  let current;
  for (const heading of headings) {
    if (heading.getBoundingClientRect().top - offset <= 8) current = heading;
    else break;
  }
  const link = current ? tocLinks.get(current.id) : undefined;
  if (link === activeLink) return;
  activeLink?.removeAttribute('aria-current');
  sidebar.querySelector('.toc-h2.current')?.classList.remove('current');
  activeLink = link;
  if (!link) return;
  link.setAttribute('aria-current', 'location');
  link.closest('.toc-h2')?.classList.add('current');
  keepVisible(link);
}

window.addEventListener(
  'scroll',
  () => {
    if (!ticking) {
      ticking = true;
      requestAnimationFrame(updateActive);
    }
  },
  { passive: true },
);
window.addEventListener('hashchange', () => requestAnimationFrame(updateActive));
updateActive();
