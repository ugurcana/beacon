import { fetchRadioStations } from '../api.js';
import { navigate, registerRoute } from '../router.js';
import { renderRadioRow } from '../radio-row.js';
import { renderGroupRow } from '../group-row.js';
import { t } from '../i18n.js';

/** A section's title, the same mark the remote's other headings use. */
function heading(key) {
  const title = document.createElement('h2');
  title.className = 'section-heading';
  title.textContent = t(key);
  return title;
}

// The last answer ({items, groups}), kept while the remote is open, so
// coming back from another tab shows it at once - see home.js's keptHome.
let keptStations = null;

export function renderRadio(root) {
  root.innerHTML = `<h1 class="view-title">${t('radio.title')}</h1><div class="list" id="radio-list">${t('common.loading')}</div>`;
  const list = root.querySelector('#radio-list');

  function render({ items, groups }) {
    list.innerHTML = '';
    const grouped = groups ?? [];
    if (!items.length && !grouped.length) {
      list.innerHTML = `<div class="empty-state">${t('radio.empty')}</div>`;
      return;
    }
    if (grouped.length) {
      list.appendChild(heading('radio.groups'));
      for (const group of grouped) list.appendChild(renderGroupRow(group));
      list.appendChild(heading('radio.stations'));
    }
    if (!items.length) {
      const empty = document.createElement('div');
      empty.className = 'empty-state';
      empty.textContent = t('radio.empty');
      list.appendChild(empty);
      return;
    }
    for (const station of items) list.appendChild(renderRadioRow(station));
  }

  if (keptStations) render(keptStations);
  fetchRadioStations()
    .then(({ items, groups }) => {
      const answer = { items, groups: groups ?? [] };
      const changed = JSON.stringify(answer) !== JSON.stringify(keptStations);
      keptStations = answer;
      if (changed) render(answer);
    })
    .catch(() => {
      if (!keptStations) list.innerHTML = `<div class="empty-state">${t('radio.failed')}</div>`;
    });
}

registerRoute('/radio', renderRadio);
// More held only Radio; an installed shell left on the old hash lands on
// the Radio tab instead of a blank page.
registerRoute('/more', () => navigate('/radio'));
