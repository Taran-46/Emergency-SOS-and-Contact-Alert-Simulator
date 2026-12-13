/*
 * The patient side of the dashboard.
 *
 * One job: raise an alert with as few decisions as possible, then report back
 * what that alert produced. It talks to the same JSON API as the operator page
 * - there is no separate back end - but it only ever touches one alert, the one
 * it created.
 */
(() => {
  'use strict';

  const $ = (selector) => document.querySelector(selector);

  const els = {
    formView: $('#sos-form-view'),
    statusView: $('#sos-status-view'),
    location: $('#sos-location'),
    description: $('#sos-description'),
    send: $('#sos-send'),
    sendSub: $('#sos-send-sub'),
    banner: $('#sos-banner'),
    bannerTitle: $('#sos-banner-title'),
    bannerSub: $('#sos-banner-sub'),
    id: $('#sos-id'),
    status: $('#sos-status'),
    severity: $('#sos-severity'),
    countdown: $('#sos-countdown'),
    deliveries: $('#sos-deliveries'),
    resolve: $('#sos-resolve'),
    toast: $('#toast'),
  };

  let alertId = null;          // set once the alert is created

  let toastTimer = null;

  // ------------------------------------------------------------------ helpers

  function chosenSeverity() {
    const picked = document.querySelector('input[name="severity"]:checked');
    return picked ? picked.value : 'Critical';
  }

  function toast(message) {
    els.toast.textContent = message;
    els.toast.classList.add('is-on');
    clearTimeout(toastTimer);
    toastTimer = setTimeout(() => els.toast.classList.remove('is-on'), 3600);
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
    if (!response.ok) throw new Error(data.error || 'request failed (' + response.status + ')');
    return data;
  }

  /** Minutes left in the response window, or null once the alert is answered. */
  function minutesLeft(alert) {
    if (!alert) return null;
    if (alert.responseMinutes !== null && alert.responseMinutes !== undefined) return null;
    return Math.max(0, Math.ceil(alert.window - alert.ageMinutes));
  }

  function readableWait(minutes) {
    if (minutes === null) return '—';
    if (minutes <= 0) return 'window passed';
    if (minutes < 60) return minutes + ' min';
    const hours = Math.floor(minutes / 60);
    const rest = minutes % 60;
    return rest === 0 ? hours + ' h' : hours + ' h ' + rest + ' min';
  }

  // ------------------------------------------------------------------- send

  async function send() {
    const location = els.location.value.trim();
    els.send.disabled = true;
    els.sendSub.textContent = 'Sending…';
    try {
      const result = await post('/api/alerts', {
        severity: chosenSeverity(),
        location: location,
        description: els.description.value.trim(),
      });
      alertId = result.id;
      els.formView.hidden = true;
      els.statusView.hidden = false;
      els.id.textContent = alertId;
      await refresh();
      toast('Alert ' + alertId + ' sent');
    } catch (error) {
      toast(error.message);
      els.send.disabled = false;
      els.sendSub.textContent = 'Alerts the contacts on your list';
    }
  }

  // ------------------------------------------------------------------ status

  async function refresh() {
    if (!alertId) return;
    let state;
    try {
      const response = await fetch('/api/state', { cache: 'no-store' });
      if (!response.ok) throw new Error('server returned ' + response.status);
      state = await response.json();
    } catch (error) {
      return; // keep showing the last known state rather than blanking the page
    }

    const alert = findAlert(state, alertId);
    if (!alert) return;
    render(alert);
  }

  function findAlert(state, id) {
    for (const list of [state.queue, state.history]) {
      for (const alert of list || []) {
        if (alert.id === id) return alert;
      }
    }
    return null;
  }

  function render(alert) {
    els.status.textContent = alert.statusLabel;
    els.severity.textContent = alert.severity;
    els.countdown.textContent = readableWait(minutesLeft(alert));

    const settled = alert.status !== 'OPEN';
    els.banner.classList.toggle('is-acknowledged', alert.status === 'ACKNOWLEDGED');
    els.banner.classList.toggle('is-resolved', alert.status === 'RESOLVED');

    if (alert.status === 'OPEN') {
      els.bannerTitle.textContent = alert.overdue ? 'Still waiting — overdue' : 'Alert sent';
      els.bannerSub.textContent = alert.overdue
        ? 'Nobody has acknowledged this yet. The operator can see it.'
        : 'Help has been requested and your contacts notified.';
    } else if (alert.status === 'ACKNOWLEDGED') {
      els.bannerTitle.textContent = 'Someone is responding';
      els.bannerSub.textContent = 'Your alert has been acknowledged and is being handled.';
    } else {
      els.bannerTitle.textContent = 'Resolved';
      els.bannerSub.textContent = 'This alert has been closed.';
    }

    if (settled) els.resolve.hidden = true;
    renderDeliveries(alert);
  }

  function renderDeliveries(alert) {
    const delivered = alert.notifications.filter((n) => n.status === 'DELIVERED').length;
    const total = alert.notifications.length;

    els.deliveries.replaceChildren();

    if (total === 0) {
      const empty = document.createElement('p');
      empty.className = 'sos-empty';
      empty.textContent = 'No contacts are active on the list yet. Tell the operator.';
      els.deliveries.append(empty);
      return;
    }

    const summary = document.createElement('p');
    summary.className = 'sos-summary';
    summary.textContent = delivered + ' of ' + total + ' delivery attempt'
      + (total === 1 ? '' : 's') + ' succeeded';
    els.deliveries.append(summary);

    const list = document.createElement('ul');
    list.className = 'sos-list';
    for (const note of alert.notifications) {
      const item = document.createElement('li');
      item.className = 'sos-item';

      const dot = document.createElement('i');
      dot.className = 'dot ' + (note.status === 'DELIVERED' ? 'is-ok' : 'is-bad');

      const who = document.createElement('span');
      who.className = 'sos-who';
      who.textContent = note.contact;

      const how = document.createElement('span');
      how.className = 'sos-how';
      how.textContent = note.channel + ' · ' + note.statusLabel;

      item.append(dot, who, how);
      list.append(item);
    }
    els.deliveries.append(list);
  }

  // --------------------------------------------------------------- resolving

  async function resolve() {
    if (!alertId) return;
    els.resolve.disabled = true;
    try {
      await post('/api/alerts/' + encodeURIComponent(alertId) + '/resolve',
        { note: 'Cancelled by the person who raised it' });
      toast('Alert cancelled');
      await refresh();
    } catch (error) {
      toast(error.message);
      els.resolve.disabled = false;
    }
  }

  // ------------------------------------------------------------------- wiring

  els.send.addEventListener('click', send);
  els.resolve.addEventListener('click', resolve);

  document.querySelectorAll('input[name="severity"]').forEach((input) => {
    input.addEventListener('change', () => {
      els.sendSub.textContent = 'Sends a ' + chosenSeverity().toLowerCase() + ' alert';
    });
  });

  // A deep link of the form sos.html?id=SOS-... opens straight onto that
  // alert's status. Useful for a bookmark, and it lets a screenshot show the
  // status view without driving the page.
  const linked = new URLSearchParams(location.search).get('id');
  if (linked) {
    alertId = linked;
    els.formView.hidden = true;
    els.statusView.hidden = false;
    els.id.textContent = alertId;
    refresh();
  }

  setInterval(() => {
    if (!document.hidden) refresh();
  }, 2500);
  document.addEventListener('visibilitychange', () => {
    if (!document.hidden) refresh();
  });
})();
