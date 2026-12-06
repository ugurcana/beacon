// group-row.js — a radio group's row in the Radio tab's Groups section. A
// tap plays the group from the station it was last left on; changing a
// group is the app's business, as with a station.

import { fireCommand } from './api.js';
import { createArt } from './art.js';
import { n, t } from './i18n.js';

export function renderGroupRow(group) {
  const row = document.createElement('div');
  row.className = 'row';
  row.appendChild(createArt(group.favicon_url, 'mdi-playlist-music'));

  const main = document.createElement('div');
  main.className = 'row-main';
  const title = document.createElement('div');
  title.className = 'row-title';
  title.textContent = group.name;
  main.appendChild(title);

  const subtitle = document.createElement('div');
  subtitle.className = 'row-subtitle';
  const count = group.station_count ?? 0;
  subtitle.textContent = t(count === 1 ? 'radio.stationCount1' : 'radio.stationCountN', {
    count: n(count),
  });
  main.appendChild(subtitle);
  row.appendChild(main);

  // An empty group has nothing to play. The same dimming a pending row
  // uses, plus no handler, rather than a row that silently does nothing.
  if (!count) {
    row.classList.add('row--busy');
    row.setAttribute('aria-disabled', 'true');
    return row;
  }

  row.addEventListener('click', () => fireCommand('play-radio-group', { groupId: group.id }));
  return row;
}
