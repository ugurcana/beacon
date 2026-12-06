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

export function renderRadio(root) {
  root.innerHTML = `<h1 class="view-title">${t('radio.title')}</h1><div class="list" id="radio-list">${t('common.loading')}</div>`;
  const list = root.querySelector('#radio-list');

  fetchRadioStations()
    .then(({ items, groups }) => {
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
    })
    .catch(() => {
      list.innerHTML = `<div class="empty-state">${t('radio.failed')}</div>`;
    });
}

registerRoute('/radio', renderRadio);
// More held only Radio; an installed shell left on the old hash lands on
// the Radio tab instead of a blank page.
registerRoute('/more', () => navigate('/radio'));
