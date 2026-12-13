(() => {
  'use strict';

  const $ = (selector, root = document) => root.querySelector(selector);

  const els = {
    clock: $('#clock'),
    date: $('#date'),
    live: $('#live'),
    liveLabel: $('#live-label'),
    statOpen: $('#stat-open'),
    statCritical: $('#stat-critical'),
    statOverdue: $('#stat-overdue'),
    statDelivery: $('#stat-delivery-value'),
    queue: $('#queue'),
    queueCount: $('#queue-count'),
    contacts: $('#contacts'),
    contactCount: $('#contact-count'),
    matrix: $('#matrix'),
    history: $('#history'),
    raiseDialog: $('#raise-dialog'),
    raiseForm: $('#raise-form'),
    raiseLocation: $('#raise-location'),
    resolveDialog: $('#resolve-dialog'),
    resolveForm: $('#resolve-form'),
    resolveTarget: $('#resolve-target'),
    resolveNote: $('#resolve-note'),
    detailDialog: $('#detail-dialog'),
    detailId: $('#detail-id'),
    detailTitle: $('#detail-title'),
    detailBody: $('#detail-body'),
    toast: $('#toast'),
  };

  let state = null;
  let resolveTargetId = null;
  let toastTimer = null;

  // ---------------------------------------------------------------- DOM utils

  function h(tag, props = {}, ...children) {
    const node = document.createElement(tag);
    for (const [key, value] of Object.entries(props)) {
      if (value === null || value === undefined || value === false) continue;
      if (key === 'class') node.className = value;
      else if (key === 'text') node.textContent = value;
      else if (key === 'dataset') Object.assign(node.dataset, value);
      else if (key.startsWith('on') && typeof value === 'function') {
        node.addEventListener(key.slice(2).toLowerCase(), value);
      } else if (value === true) {
        node.setAttribute(key, '');
      } else {
        node.setAttribute(key, value);
      }
    }
    append(node, children);
    return node;
  }

  function append(node, children) {
    for (const child of children.flat(Infinity)) {
      if (child === null || child === undefined || child === false) continue;
      node.append(child instanceof Node ? child : document.createTextNode(String(child)));
    }
  }

  function emptyState(title, line) {
    return h('div', { class: 'empty' }, h('strong', { text: title }), line);
  }

  function sevClass(severity) {
    return 'sev-' + String(severity).toLowerCase();
  }

  function statusClass(status) {
    if (status === 'ACKNOWLEDGED') return 'is-ack';
    if (status === 'RESOLVED') return 'is-resolved';
    return '';
  }

  // -------------------------------------------------------------------- time

  function ageOf(iso) {
    const started = new Date(iso).getTime();
    if (!Number.isFinite(started)) return '—';
    const minutes = Math.max(0, (Date.now() - started) / 60000);
    if (minutes < 1) return 'now';
    if (minutes < 60) return Math.floor(minutes) + 'm';
    const hours = minutes / 60;
    if (hours < 24) return Math.floor(hours) + 'h';
    return Math.floor(hours / 24) + 'd';
  }

  function tickClock() {
    const now = new Date();
    els.clock.textContent = now.toLocaleTimeString('en-GB', { hour12: false });
    els.date.textContent = now.toLocaleDateString(undefined, {
      weekday: 'short', day: '2-digit', month: 'short', year: 'numeric',
    });
  }

  // ------------------------------------------------------------------- fetch

  async function load() {
    try {
      const response = await fetch('/api/state', { cache: 'no-store' });
      if (!response.ok) throw new Error('server returned ' + response.status);
      state = await response.json();
      render();
      setLive(true);
    } catch (error) {
      setLive(false);
    }
  }

  async function post(url, payload) {
    const body = new URLSearchParams();
    for (const [key, value] of Object.entries(payload || {})) {
      if (value !== undefined && value !== null) body.set(key, value);
    }
    const response = await fetch(url, {
      method: 'POST',
      headers: { 'Content-Type': 'application/x-www-form-urlencoded;charset=UTF-8' },
      body: body.toString(),
    });
    const data = await response.json().catch(() => ({}));
    if (!response.ok) {
      throw new Error(data.error || 'request failed (' + response.status + ')');
    }
    return data;
  }

  function setLive(on) {
    els.live.classList.toggle('is-off', !on);
    els.liveLabel.textContent = on ? 'Live' : 'Offline';
  }

  function toast(message) {
    els.toast.textContent = message;
    els.toast.classList.add('is-on');
    clearTimeout(toastTimer);
    toastTimer = setTimeout(() => els.toast.classList.remove('is-on'), 3200);
  }

  // ------------------------------------------------------------------ render

  function render() {
    const stats = state.stats;
    els.statOpen.textContent = stats.open;
    els.statCritical.textContent = stats.criticalOpen;
    els.statCritical.closest('.stat').classList.toggle('is-hot', stats.criticalOpen > 0);
    els.statOverdue.textContent = stats.overdue;
    els.statOverdue.closest('.stat').classList.toggle('is-hot', stats.overdue > 0);
    els.statDelivery.textContent = stats.deliveryRate;

    renderQueue();
    renderContacts();
    renderMatrix();
    renderHistory();
  }

  function renderQueue() {
    els.queue.replaceChildren();
    els.queueCount.textContent = state.queue.length;

    if (state.queue.length === 0) {
      els.queue.append(emptyState('Queue empty', 'Every open alert has been acknowledged.'));
      return;
    }
    for (const alert of state.queue) {
      els.queue.append(alertCard(alert));
    }
  }

  function alertCard(alert) {
    const card = h('article', {
      class: 'alert ' + sevClass(alert.severity) + (alert.overdue ? ' is-overdue' : ''),
      tabindex: '0',
      role: 'button',
      'aria-label': alert.severity + ' alert at ' + alert.location,
      onclick: () => openDetail(alert),
      onkeydown: (event) => {
        if (event.key === 'Enter' || event.key === ' ') {
          event.preventDefault();
          openDetail(alert);
        }
      },
    });

    card.append(
      h('div', { class: 'alert-top' },
        h('span', { class: 'alert-sev', text: alert.severity }),
        h('span', { class: 'alert-id', text: alert.id }),
        h('span', { class: 'alert-age', text: ageOf(alert.createdAt) }),
      ),
      h('h3', { class: 'alert-title', text: alert.location }),
    );

    if (alert.description) {
      card.append(h('p', { class: 'alert-desc', text: alert.description }));
    }

    const foot = h('div', { class: 'alert-foot' },
      h('span', { class: 'chip ' + statusClass(alert.status), text: alert.statusLabel }),
    );
    if (alert.overdue) {
      foot.append(h('span', { class: 'chip is-overdue', text: 'Overdue' }));
    }
    foot.append(h('span', { class: 'alert-meta', text: deliverySummary(alert) }));

    const actions = h('div', { class: 'alert-actions' });
    if (alert.status === 'OPEN') {
      actions.append(miniButton(alert.id, 'ack', 'Acknowledge'));
    }
    if (alert.level < 4) {
      actions.append(miniButton(alert.id, 'escalate', 'Escalate'));
    }
    actions.append(miniButton(alert.id, 'resolve', 'Resolve', true));
    foot.append(actions);

    card.append(foot);
    return card;
  }

  function miniButton(id, action, label, danger = false) {
    return h('button', {
      class: 'mini' + (danger ? ' is-danger' : ''),
      type: 'button',
      dataset: { id, act: action },
      text: label,
    });
  }

  function deliverySummary(alert) {
    const total = alert.notifications.length;
    if (total === 0) return 'no attempts';
    const delivered = alert.notifications.filter((item) => item.status === 'DELIVERED').length;
    return delivered + '/' + total + ' delivered';
  }

  function renderContacts() {
    els.contacts.replaceChildren();
    els.contactCount.textContent = state.contacts.length;

    if (state.contacts.length === 0) {
      els.contacts.append(emptyState('No contacts', 'Add a contact from the console.'));
      return;
    }

    for (const contact of state.contacts) {
      const pips = h('span', { class: 'pips p' + contact.priority });
      for (let index = 1; index <= 5; index++) {
        pips.append(h('i', { class: index <= contact.priority ? 'on' : '' }));
      }

      const detail = [contact.relationship, contact.phone || contact.email]
        .filter(Boolean)
        .join(' · ');

      els.contacts.append(
        h('div', { class: 'contact' + (contact.active ? '' : ' is-paused') },
          pips,
          h('div', {},
            h('div', { class: 'contact-name', text: contact.name }),
            h('div', { class: 'contact-meta', text: detail }),
          ),
          h('button', {
            class: 'switch',
            type: 'button',
            role: 'switch',
            'aria-checked': String(contact.active),
            'aria-label': (contact.active ? 'Pause ' : 'Resume ') + contact.name,
            title: contact.active ? 'Pause notifications' : 'Resume notifications',
            onclick: () => toggleContact(contact.id),
          }),
        ),
      );
    }
  }

  function renderMatrix() {
    const matrix = state.matrix;
    els.matrix.replaceChildren();

    const table = h('table', { class: 'matrix' });

    const headRow = h('tr', {}, h('th', { text: 'Severity' }));
    for (const channel of matrix.channels) {
      headRow.append(h('th', { text: channel }));
    }
    headRow.append(h('th', { text: 'Total' }));
    table.append(h('thead', {}, headRow));

    const body = h('tbody');
    for (const row of matrix.rows) {
      const tr = h('tr', {}, h('td', { text: row.severity }));
      for (const cell of row.cells) {
        const rate = cell.attempts === 0 ? 0 : cell.rate;
        const tone = cell.attempts === 0 ? '' : rate >= 90 ? 'good' : rate >= 60 ? 'mid' : 'bad';
        tr.append(
          h('td', { class: 'cell' },
            h('span', { class: 'ratio', text: cell.delivered + '/' + cell.attempts }),
            h('span', { class: 'meter' },
              h('i', { class: tone, style: 'width:' + rate + '%' }),
            ),
          ),
        );
      }
      tr.append(h('td', { text: row.total }));
      body.append(tr);
    }
    table.append(body);

    const footRow = h('tr', {}, h('td', { text: 'All' }));
    for (const total of matrix.columnTotals) footRow.append(h('td', { text: total }));
    footRow.append(h('td', { text: matrix.grandTotal }));
    table.append(h('tfoot', {}, footRow));

    els.matrix.append(table);
  }

  function renderHistory() {
    els.history.replaceChildren();

    if (state.history.length === 0) {
      els.history.append(emptyState('Nothing yet', 'Raised alerts will appear here.'));
      return;
    }

    const table = h('table', { class: 'history-table' });
    table.append(h('thead', {}, h('tr', {},
      h('th', { text: 'Alert' }),
      h('th', { text: 'Severity' }),
      h('th', { class: 'col-where', text: 'Location' }),
      h('th', { text: 'Status' }),
      h('th', { text: 'Age' }),
    )));

    const body = h('tbody');
    for (const alert of state.history.slice(0, 9)) {
      body.append(h('tr', { onclick: () => openDetail(alert) },
        h('td', { class: 'mono', text: alert.id }),
        h('td', {}, h('span', { class: 'sev-text ' + sevClass(alert.severity), text: alert.severity })),
        h('td', { class: 'where col-where', text: alert.location }),
        h('td', { text: alert.statusLabel }),
        h('td', { class: 'mono', text: ageOf(alert.createdAt) }),
      ));
    }
    table.append(body);
    els.history.append(table);
  }

  // ------------------------------------------------------------------ detail

  function openDetail(alert) {
    els.detailId.textContent = alert.id;
    els.detailTitle.textContent = alert.location;

    const body = els.detailBody;
    body.replaceChildren();

    body.append(h('div', { class: 'detail-grid' },
      detailCell('Severity', alert.severity),
      detailCell('Status', alert.statusLabel),
      detailCell('Age', ageOf(alert.createdAt)),
      detailCell('Window', alert.window + ' min'),
    ));

    if (alert.description) {
      body.append(h('p', { class: 'sheet-note', style: 'margin:0 0 18px', text: alert.description }));
    }

    body.append(h('h3', { text: 'Timeline' }));
    const timeline = h('ul', { class: 'timeline' });
    for (const entry of alert.timeline) timeline.append(h('li', { text: entry }));
    body.append(timeline);

    if (alert.notifications.length > 0) {
      body.append(h('h3', { text: 'Deliveries · ' + alert.notifications.length }));

      const table = h('table', { class: 'deliveries' });
      table.append(h('thead', {}, h('tr', {},
        h('th', { text: 'Channel' }),
        h('th', { text: 'Contact' }),
        h('th', { text: 'Result' }),
        h('th', { text: 'Detail' }),
      )));

      const rows = h('tbody');
      for (const item of alert.notifications) {
        rows.append(h('tr', {},
          h('td', { class: 'chan', text: item.channel }),
          h('td', { text: item.contact }),
          h('td', { class: item.status === 'DELIVERED' ? 'ok' : 'bad', text: item.statusLabel }),
          h('td', { text: item.detail }),
        ));
      }
      table.append(rows);

      body.append(h('div', { class: 'detail-scroll' }, table));
    }

    els.detailDialog.showModal();
  }

  function detailCell(label, value) {
    return h('div', {},
      h('span', { class: 'k', text: label }),
      h('span', { class: 'v', text: value }),
    );
  }

  // ----------------------------------------------------------------- actions

  async function runAction(id, action) {
    if (action === 'resolve') {
      openResolve(id);
      return;
    }
    try {
      await post('/api/alerts/' + encodeURIComponent(id) + '/' + action, {});
      await load();
      toast(action === 'ack' ? 'Alert acknowledged' : 'Severity raised one level');
    } catch (error) {
      toast(error.message);
    }
  }

  function openResolve(id) {
    resolveTargetId = id;
    els.resolveTarget.textContent = id;
    els.resolveNote.value = '';
    els.resolveDialog.showModal();
    els.resolveNote.focus();
  }

  async function toggleContact(id) {
    try {
      await post('/api/contacts/' + encodeURIComponent(id) + '/toggle', {});
      await load();
    } catch (error) {
      toast(error.message);
    }
  }

  // ------------------------------------------------------------------ events

  document.addEventListener('click', (event) => {
    const button = event.target.closest('.mini[data-act]');
    if (!button) return;
    event.stopPropagation();
    event.preventDefault();
    runAction(button.dataset.id, button.dataset.act);
  });

  for (const button of document.querySelectorAll('[data-close]')) {
    button.addEventListener('click', () => {
      const dialog = button.closest('dialog');
      if (dialog) dialog.close();
    });
  }

  $('#refresh').addEventListener('click', () => load());

  $('#raise-open').addEventListener('click', () => {
    els.raiseForm.reset();
    const high = document.querySelector('input[name="severity"][value="High"]');
    if (high) high.checked = true;
    els.raiseDialog.showModal();
    setTimeout(() => els.raiseLocation.focus(), 30);
  });

  els.raiseForm.addEventListener('submit', async (event) => {
    event.preventDefault();
    const data = new FormData(els.raiseForm);
    try {
      const result = await post('/api/alerts', {
        severity: data.get('severity'),
        location: data.get('location'),
        description: data.get('description'),
      });
      els.raiseDialog.close();
      toast('Alert ' + result.id + ' dispatched');
      await load();
    } catch (error) {
      toast(error.message);
    }
  });

  els.resolveForm.addEventListener('submit', async (event) => {
    event.preventDefault();
    if (!resolveTargetId) return;
    try {
      await post('/api/alerts/' + encodeURIComponent(resolveTargetId) + '/resolve', {
        note: els.resolveNote.value,
      });
      els.resolveDialog.close();
      toast('Alert resolved');
      await load();
    } catch (error) {
      toast(error.message);
    }
  });

  // -------------------------------------------------------------------- boot

  tickClock();
  setInterval(tickClock, 1000);

  load();
  setInterval(() => {
    if (!document.hidden) load();
  }, 2500);
  document.addEventListener('visibilitychange', () => {
    if (!document.hidden) load();
  });
})();