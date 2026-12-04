'use strict';

const $ = (selector, root = document) => root.querySelector(selector);
const $$ = (selector, root = document) => [...root.querySelectorAll(selector)];
const DRONE = '/api/drone-service/v1/drone';
const FLEET = '/api/drone-service/v1/flotte';
const ORDER = '/api/commande-service/v1/commande';
const SERVICE = '/api/slice-service/v1/service';
const PAGE_SIZE = 25;
const EVENT_LIMIT = 1500;
const data = { drones: {}, fleets: {}, orders: {}, pending: null };
const selected = new Set();
let tenant, stream, view, target, projection, currentFleet, currentOrder, expiryTimer;
let events = [];
let received = 0;
let pollTimer, pollVersion = 0;
let eventPaint;
let operationCount = 0;

function display(value) {
  return value === undefined || value === null || value === '' ? '—' : String(value);
}

function node(tag, text, className) {
  const el = document.createElement(tag);
  el.textContent = display(text);
  if (className) el.className = className;
  return el;
}

function button(text, action) {
  const el = node('button', text);
  el.type = 'button';
  el.addEventListener('click', action);
  return el;
}

function table(root, headings, rows, empty = 'Aucun résultat') {
  if (!rows.length) {
    root.replaceChildren(node('p', empty));
    return;
  }
  const wrapper = node('div', '', 'table-scroll');
  wrapper.textContent = '';
  const el = document.createElement('table');
  const header = el.createTHead().insertRow();
  headings.forEach(title => header.append(node('th', title)));
  const body = el.createTBody();
  for (const cells of rows) {
    const row = body.insertRow();
    for (const content of cells) {
      const cell = row.insertCell();
      if (content instanceof Node) cell.append(content);
      else cell.textContent = display(content);
    }
  }
  const previous = root.firstElementChild?.scrollTop || 0;
  wrapper.append(el);
  root.replaceChildren(wrapper);
  wrapper.scrollTop = previous;
}

function stats(root, entries) {
  root.replaceChildren(...entries.map(([label, value]) => {
    const card = document.createElement('div');
    card.className = 'stat';
    card.append(node('span', label), node('strong', value));
    return card;
  }));
}

const values = form => Object.fromEntries(new FormData(form));
const segment = value => encodeURIComponent(value.trim());
const ids = value => [...new Set(value.trim().split(/[\s,]+/).filter(Boolean))];
const time = value => value ? new Date(value).toLocaleString('fr-CA', { fractionalSecondDigits: 3,
  hour: '2-digit', minute: '2-digit', second: '2-digit', year: 'numeric', month: '2-digit', day: '2-digit' }) : '—';
const ms = value => Number.isFinite(value) ? value.toLocaleString('fr-CA', { maximumFractionDigits: 1 }) + ' ms' : '—';

function notice(message, error = false) {
  const el = $('#notice');
  el.textContent = message;
  el.hidden = !message;
  el.classList.toggle('error', error);
}

async function request(path, method = 'GET', body, key) {
  const activeTenant = tenant;
  const headers = { 'X-Dashboard-Request': '1' };
  if (body !== undefined) headers['Content-Type'] = 'application/json';
  if (key) headers['Idempotency-Key'] = key;
  const response = await fetch(path, { method, headers, cache: 'no-store',
    body: body === undefined ? undefined : JSON.stringify(body) });
  const text = await response.text();
  let result;
  try { result = JSON.parse(text); } catch { result = text; }
  if (path !== '/demo/session' && activeTenant !== tenant) throw new Error('Session modifiée');
  if (response.status === 401 && tenant) disconnect('Session expirée. Reconnectez-vous.');
  if (!response.ok) {
    const error = new Error('HTTP ' + response.status + ' · ' +
      (result?.message || result?.detail || result?.error || (typeof result === 'string' && result.slice(0, 250)) || 'Requête refusée'));
    error.status = response.status;
    throw error;
  }
  return { body: result, status: response.status };
}

function onForm(selector, action) {
  const form = $(selector);
  form.addEventListener('submit', event => {
    event.preventDefault();
    const payload = values(form);
    run(() => action(payload, event.submitter), form);
  });
}

async function run(action, form) {
  const buttons = form ? $$('button:not(:disabled)', form) : [];
  buttons.forEach(el => el.disabled = true);
  operationCount++;
  $('#logout').disabled = true;
  notice('');
  try { await action(); }
  catch (error) { notice(error.message, true); }
  finally {
    buttons.forEach(el => el.disabled = false);
    $('#logout').disabled = --operationCount > 0;
    paintOrderForms();
  }
}

function cacheKey() { return 'candronex-demo-v1/' + tenant; }

function save() {
  try { localStorage.setItem(cacheKey(), JSON.stringify(data)); }
  catch { notice('Le stockage navigateur est indisponible. Les références restent en mémoire.', true); }
}

function connected(identity) {
  tenant = identity.clientId;
  try { Object.assign(data, JSON.parse(localStorage.getItem(cacheKey()) || '{}')); } catch { /* Cache indisponible */ }
  $('#identity').textContent = tenant;
  $('#workspace').hidden = false;
  $('#login').hidden = true;
  $('#logout').hidden = false;
  expiryTimer = setTimeout(() => disconnect('Session expirée. Reconnectez-vous.'),
    Math.max(0, new Date(identity.expiresAt) - Date.now()));
  paintDrones();
  paintFleets();
  paintOrders();
  paintOrderForms();
  navigate();
  openStream();
}

function disconnect(message = '') {
  clearTimeout(expiryTimer);
  stream?.close();
  stream = null;
  tenant = undefined;
  view = target = projection = currentFleet = currentOrder = undefined;
  Object.assign(data, { drones: {}, fleets: {}, orders: {}, pending: null });
  selected.clear();
  events = [];
  received = 0;
  stopPolling();
  $$('form', $('#workspace')).forEach(form => form.reset());
  $$('.event-filters input').forEach(input => input.value = '');
  $('#fleet-detail').hidden = true;
  $('#lifecycle').hidden = true;
  $('#cycle-response').hidden = true;
  $('#raw').close();
  for (const el of $$('.order-result, .events-table, .saga, .projection-table, .counters, #metrics, #demo-progress, #batch-progress, #raw-meta, #raw-json, #cycle-response, #service-detail')) {
    el.replaceChildren();
  }
  $('#order-content').replaceChildren();
  $('#identity').textContent = '';
  $('#stream-status').textContent = 'Hors ligne';
  $('#workspace').hidden = true;
  $('#login').hidden = false;
  $('#logout').hidden = true;
  notice(message);
}

function navigate() {
  const path = location.hash.slice(1);
  const active = $$('nav a').find(link => link.hash === '#' + path) || $('nav a');
  view = active.hash.slice(1);
  $('#title').textContent = active.textContent;
  $$('.view').forEach(section => section.hidden = section.id !== view);
  $$('nav a').forEach(link => {
    if (link === active) link.setAttribute('aria-current', 'page');
    else link.removeAttribute('aria-current');
  });
  restartPolling();
  scheduleEvents();
}

function rememberDrone(drone) {
  data.drones[drone.droneId] = drone;
  save();
}

function randomDigits(count) {
  return [...crypto.getRandomValues(new Uint8Array(count))].map(value => value % 10).join('');
}

async function createBatch(count, status) {
  const created = [];
  const failures = [];
  const runId = crypto.randomUUID().slice(0, 8);
  let next = 0;
  await Promise.all(Array.from({length: Math.min(4, count)}, async () => {
    while (tenant && next < count) {
      const index = ++next;
      try {
        const drone = (await request(DRONE, 'POST', { droneId: 'DEMO-' + runId + '-' + index,
          imsi: '99970' + randomDigits(10), iccid: '899997' + randomDigits(13), typeSim: 'ESIM' })).body;
        rememberDrone(drone);
        created.push(drone.droneId);
      } catch (error) {
        failures.push(error.message);
      }
      status.textContent = created.length + ' enregistrés sur ' + count + ' · ' + failures.length + ' erreurs';
    }
  }));
  paintDrones();
  return { created, failures };
}

function filteredDrones() {
  const search = $('#drone-search').value.toLowerCase();
  const status = $('#drone-status').value;
  return Object.values(data.drones).filter(drone => drone.droneId.toLowerCase().includes(search)
    && (!status || drone.statut === status)).sort((a, b) => a.droneId.localeCompare(b.droneId));
}

function showSelection() {
  $('#fleet-selection').textContent = selected.size + ' drone(s) sélectionné(s) dans la liste';
}

function paintDrones() {
  table($('#drone-table'), ['Sélection', 'Drone', 'État', 'SIM', 'Services'], filteredDrones().map(drone => {
    const pick = document.createElement('input');
    pick.type = 'checkbox';
    pick.checked = selected.has(drone.droneId);
    pick.setAttribute('aria-label', 'Sélectionner ' + drone.droneId);
    pick.onchange = () => {
      if (pick.checked) selected.add(drone.droneId);
      else selected.delete(drone.droneId);
      showSelection();
    };
    const service = button('Ordres connus', () => {
      $('#order-content').replaceChildren(node('p', 'Ordres connus pour ' + drone.droneId));
      $('#lifecycle').hidden = true;
      const matches = Object.values(data.orders).filter(order => order.droneIds?.includes(drone.droneId));
      table($('#order-content'), ['Ordre', 'Flotte'], matches.map(order => [
        button(order.id, () => run(() => readOrder(order.id))), order.fleet
      ]));
      location.hash = 'commandes';
    });
    return [pick, drone.droneId, drone.statut, drone.typeSim, service];
  }));
  showSelection();
}

function setFleetInputs(id) {
  $$('.submit-order input[name=fleet]').forEach(input => input.value = id);
  $('#demo-fleet').value = id;
  $('#fleet-select').value = id;
}

function paintFleets() {
  for (const select of [$('#demo-fleet'), $('#fleet-select')]) {
    select.replaceChildren(new Option('Choisir une flotte', ''), ...Object.values(data.fleets)
      .map(fleet => new Option(fleet.nom + ' · ' + fleet.drones.length + ' drones', fleet.id)));
    if (currentFleet) select.value = currentFleet;
  }
  const fleet = data.fleets[currentFleet];
  $('#fleet-detail').hidden = !fleet;
  if (!fleet) return;
  $('#fleet-name').textContent = fleet.nom;
  $('#fleet-meta').textContent = fleet.id + ' · ' + fleet.drones.length
    + ' drones · version de composition ' + fleet.versionComposition;
  table($('#fleet-members'), ['Drone'], fleet.drones.map(id => [
    button(id, () => run(async () => { await readDrone(id); location.hash = 'drones'; }))
  ]));
  const orders = Object.values(data.orders).filter(item => item.fleet === fleet.id);
  table($('#fleet-orders'), ['Ordre', 'Soumis'], orders.map(order => [
    button(order.id, () => track(fleet.id, order.id, 'suivi')), time(order.submittedAt)
  ]));
}

function rememberFleet(fleet) {
  data.fleets[fleet.id] = fleet;
  currentFleet = fleet.id;
  save();
  paintFleets();
  setFleetInputs(fleet.id);
}

async function readDrone(id) {
  const drone = (await request(DRONE + '/' + segment(id))).body;
  rememberDrone(drone);
  paintDrones();
}

function paintOrders() {
  const orders = Object.values(data.orders).slice(-50).reverse();
  table($('#order-history'), ['Ordre connu', 'Flotte', 'Suivi'], orders.map(order => [
    button(order.id, () => run(() => readOrder(order.id))), order.fleet,
    order.fleet ? button('Suivre', () => track(order.fleet, order.id, 'suivi')) : '—'
  ]));
  paintFleets();
}

function paintOrderForms() {
  $$('.retry-order').forEach(el => el.disabled = !data.pending || operationCount > 0);
  $$('.pending-order').forEach(el => el.textContent = data.pending
    ? 'Demande réessayable · ' + data.pending.key + ' · flotte ' + data.pending.body.flotteId : '');
}

async function submitOrder(form, retry) {
  if (!retry) {
    if (data.pending && !window.confirm('Remplacer la demande en attente par un nouvel ordre ?')) return;
    const typesService = [];
    if (form.elements.c2.checked) typesService.push('C2');
    if (form.elements.image.checked) typesService.push('IMAGERIE');
    if (!typesService.length) throw new Error('Choisissez au moins un service.');
    data.pending = { key: crypto.randomUUID(), body: { flotteId: form.elements.fleet.value.trim(),
      typesService, submittedAt: new Date().toISOString() } };
    save();
  }
  const entry = data.pending;
  const started = performance.now();
  const {status, body} = await request(ORDER + '/flotte', 'POST', entry.body, entry.key);
  const accepted = { id: body.commandeId, fleet: entry.body.flotteId, key: entry.key,
    submittedAt: entry.body.submittedAt, status, roundTrip: performance.now() - started,
    droneIds: [...new Set(body.elements.map(item => item.droneId))], elements: body.elements.length };
  data.orders[accepted.id] = accepted;
  data.pending = null;
  save();
  paintOrders();
  for (const root of $$('.order-result')) stats(root, [
    ['HTTP', status === 202 ? '202 · Accepté pour traitement' : status === 200 ? '200 · Ordre existant' : status],
    ['Commande', accepted.id], ['Flotte', accepted.fleet], ['Idempotence', accepted.key],
    ['Drones', accepted.droneIds.length], ['Éléments', accepted.elements],
    ['Aller-retour HTTP', ms(accepted.roundTrip)], ['Soumission', time(accepted.submittedAt)]
  ]);
  notice(status === 202 ? 'HTTP 202 · Ordre accepté. La configuration se poursuit en arrière-plan.' : 'HTTP ' + status);
  track(accepted.fleet, accepted.id, view === 'dashboard' ? 'dashboard' : 'suivi');
}

async function readOrder(id) {
  const body = (await request(ORDER + '/' + segment(id))).body;
  currentOrder = body.commandeId;
  const previous = data.orders[currentOrder] || {id: currentOrder};
  data.orders[currentOrder] = {...previous, droneIds: [...new Set(body.elements.map(e => e.droneId))]};
  save();
  paintOrders();
  const root = $('#order-content');
  root.replaceChildren(node('h3', body.commandeId), node('p', body.etat));
  const rows = document.createElement('div');
  table(rows, ['Drone', 'Service', 'État', 'Élément'], body.elements.map(e => [
    e.droneId, e.typeService, e.etat, button(e.elementId, () => {
      const field = $('#lifecycle textarea');
      field.value = [...new Set([...ids(field.value), e.elementId])].join(', ');
    })
  ]));
  root.append(rows);
  $('#lifecycle').hidden = false;
}

function track(fleet, order, screen) {
  target = { fleet, order, page: 0, config: '', ready: '' };
  projection = undefined;
  $('#track-form').elements.fleet.value = fleet;
  $('#track-form').elements.order.value = order;
  const filter = $('#demo-events input[name=commandeId]');
  filter.value = order;
  for (const el of $$('.config-filter, .ready-filter')) el.value = '';
  if (view === screen) restartPolling();
  else location.hash = screen;
  scheduleEvents();
}

function stopPolling() {
  clearTimeout(pollTimer);
  pollVersion++;
}

function projectionPanel() {
  const root = { dashboard: '#demo-projection', suivi: '#track-projection', '5g': '#network-projection' }[view];
  return root ? $('.projection', $(root)) : null;
}

function restartPolling() {
  stopPolling();
  const panel = projectionPanel();
  if (!tenant || !panel || document.hidden) return;
  panel.querySelector('.projection-data').hidden = true;
  panel.querySelector('.projection-message').textContent = target ? 'Lecture de la projection…' : 'Sélectionnez un ordre de flotte.';
  if (target) poll(pollVersion);
}

async function poll(version) {
  const panel = projectionPanel();
  const {fleet, order, page, config, ready} = target;
  $('.config-filter', panel).value = config;
  $('.ready-filter', panel).value = ready;
  const query = new URLSearchParams({page, taille: PAGE_SIZE});
  if (config) query.set('configuration', config);
  if (ready) query.set('pret', ready);
  try {
    const result = await request(FLEET + '/' + segment(fleet) + '/ordres/' + segment(order) + '/suivi?' + query);
    if (version !== pollVersion) return;
    projection = result.body;
    paintProjection(panel, projection);
    paintMetrics();
  } catch (error) {
    if (version !== pollVersion) return;
    $('.projection-message', panel).textContent = error.status === 404
      ? 'Projection indisponible · vérifiez les identifiants ou attendez le premier événement.' : error.message;
  }
  if (version === pollVersion) pollTimer = setTimeout(() => poll(version), 3500);
}

function paintProjection(panel, item) {
  const counter = item.compteursConfiguration;
  const observedTotal = Object.values(counter).reduce((sum, n) => sum + n, 0);
  const accepted = events.find(e => e.payload.commandeId === item.ordreId
    && e.payload.eventType === 'FleetConfigurationAccepted')?.payload;
  const total = data.orders[item.ordreId]?.elements ?? accepted?.totalElements;
  const ratio = item.progressionConfigurationPourcent;
  $('.projection-message', panel).textContent = item.ordreId + ' · ' + item.flotteId;
  $('.projection-data', panel).hidden = false;
  $('.progress-label', panel).textContent = item.etatOrdre + ' · ' + ratio.toFixed(1) + ' %';
  $('progress', panel).value = ratio;
  const labels = { PENDING: 'En attente', CONFIGURING: 'En configuration', CONFIGURED: 'Configurés',
    FAILED: 'Échecs', INDETERMINATE: 'Indéterminés', CANCELLED: 'Annulés', COMPENSATED: 'Compensés',
    COMPENSATION_FAILED: 'Échecs de compensation' };
  const updated = item.misAJourLe ? Math.max(0, Math.round((Date.now() - new Date(item.misAJourLe)) / 1000)) : null;
  const submission = data.orders[item.ordreId]?.submittedAt ?? accepted?.submittedAt;
  const acceptanceDelay = submission && item.acceptedAt ? new Date(item.acceptedAt) - new Date(submission) : undefined;
  stats($('.counters', panel), [['Éléments de l’ordre', total ?? (observedTotal + ' projetés')],
    ...Object.entries(labels).map(([key,label]) => [label, counter[key] ?? 0]),
    ...Object.entries(counter).filter(([key]) => !(key in labels)),
    ['Drones READY', item.nombreDronesPrets], ['Drones connectés', item.nombreDronesConnectes],
    ['Version', item.versionProjection], ['Dernière mise à jour', time(item.misAJourLe)],
    ['Âge de la projection', updated === null ? '—' : updated + ' s'], ['Accepté à', time(item.acceptedAt)],
    ['Délai soumission → acceptation', ms(acceptanceDelay)],
    ['Premier service configuré', time(item.firstConfiguredAt)], ['Fin', time(item.completedAt)]]);
  const service = (drone, type) => drone.services.find(value => value.typeService === type);
  table($('.projection-table', panel), ['Drone', 'C2 config.', 'C2 réseau', 'Imagerie config.',
    'Imagerie réseau', 'Disponibilité', 'Erreurs'], item.drones.map(drone => {
    const c2 = service(drone, 'C2');
    const image = service(drone, 'IMAGERIE');
    return [drone.droneId, c2?.etatConfiguration, c2?.etatConnectivite, image?.etatConfiguration,
      image?.etatConnectivite, drone.etatDisponibilite,
      drone.services.filter(s => s.erreur).map(s => s.typeService + ' · ' + s.erreur).join(', ')];
  }));
  const pages = Math.max(1, Math.ceil(item.totalDronesFiltres / PAGE_SIZE));
  $('.page-label', panel).textContent = 'Page ' + (item.page + 1) + ' / ' + pages;
  $('.previous', panel).disabled = item.page === 0;
  $('.next', panel).disabled = item.page + 1 >= pages;
}

function openStream() {
  stream = new EventSource('/demo/events');
  stream.onopen = () => $('#stream-status').textContent = 'SSE connecté';
  stream.onerror = () => $('#stream-status').textContent = 'Reconnexion SSE…';
  stream.addEventListener('status', event => {
    const status = JSON.parse(event.data);
    $('#stream-status').textContent = status.busy ? 'Flux occupé' :
      status.polling ? 'Kafka en direct' : 'En attente de Kafka';
  });
  stream.onmessage = event => {
    const record = JSON.parse(event.data);
    if (record.tenant !== tenant) return;
    events.push(record);
    received++;
    if (events.length > EVENT_LIMIT) events.splice(0, events.length - EVENT_LIMIT);
    const payload = record.payload;
    if (payload.eventType === 'FleetConfigurationAccepted' && payload.commandeId && payload.flotteId) {
      const existing = data.orders[payload.commandeId] || {id: payload.commandeId};
      if (!existing.fleet) {
        data.orders[existing.id] = {...existing, fleet: payload.flotteId, submittedAt: payload.submittedAt};
        save();
        paintOrders();
      }
    }
    scheduleEvents();
  };
}

function scheduleEvents() {
  if (eventPaint) return;
  eventPaint = setTimeout(() => {
    eventPaint = undefined;
    if (!tenant) return;
    if (view === 'dashboard') paintEvents($('#demo-events'));
    if (view === 'kafka') paintEvents($('#all-events'));
    if (view === 'observabilite') paintMetrics();
  }, 250);
}

function eventFields(record) {
  const payload = record.payload;
  return {...payload, topic: record.topic,
    flotteId: payload.flotteId ?? data.orders[payload.commandeId]?.fleet,
    traceId: payload.traceId ?? payload.traceparent?.split('-')[1]};
}

function paintEvents(root) {
  const filters = $$('.event-filters input', root).map(input => [input.name, input.value.trim().toLowerCase()]);
  const filtered = events.filter(record => {
    const fields = eventFields(record);
    return filters.every(([name,value]) => !value || String(fields[name] ?? '').toLowerCase().includes(value));
  });
  const types = new Set(filtered.map(record => record.payload.eventType));
  const stages = [
    ['Commande Service / Outbox → Kafka', ['FleetConfigurationAccepted', 'CommandeAcceptee']],
    ['Slice Service', ['ServiceConfigurationStarted']],
    ['Résultat de configuration → Kafka', ['ServiceConfigure', 'ServiceConfigurationEchouee', 'ServiceConfigurationIndeterminee']],
    ['Fleet Management', ['FleetConfigurationProgressed', 'FleetConfigurationCompleted', 'FleetConfigurationPartiallyCompleted',
      'FleetConfigurationCancelled']]
  ];
  $('.saga', root).textContent = stages.map(([name, evidence]) =>
    name + ' · ' + (evidence.some(type => types.has(type)) ? 'observé' : 'non observé')).join('  →  ')
    + ' · Open5GS via les traces et les états réseau';
  const latest = filtered.slice(-120).sort((a,b) =>
    String(a.payload.occurredAt ?? a.kafkaTimestamp).localeCompare(String(b.payload.occurredAt ?? b.kafkaTimestamp))
    || a.id - b.id);
  table($('.events-table', root), ['Date', 'Événement', 'Commande', 'Flotte', 'Drone', 'Service',
    'Topic', 'Partition', 'Offset', 'JSON'], latest.map(record => {
    const p = eventFields(record);
    return [time(p.occurredAt ?? record.kafkaTimestamp), p.eventType, p.commandeId, p.flotteId, p.droneId,
      p.typeService, record.topic, record.partition, record.offset, button('Afficher', () => {
        const metadata = {eventId: p.eventId, commandeId: p.commandeId, flotteId: p.flotteId,
          droneId: p.droneId, typeService: p.typeService, correlationId: p.correlationId, traceId: p.traceId,
          topic: record.topic, partition: record.partition, offset: record.offset, kafkaTimestamp: record.kafkaTimestamp};
        $('#raw-meta').textContent = JSON.stringify(metadata, null, 2);
        $('#raw-json').textContent = record.raw;
        const service = $('#service-detail');
        service.replaceChildren();
        if (p.serviceId) {
          service.append(button('Consulter le service dans Slice Service', async event => {
            event.currentTarget.disabled = true;
            const output = document.createElement('pre');
            service.append(output);
            try {
              const result = await request(SERVICE + '/' + segment(p.serviceId));
              output.textContent = JSON.stringify(result.body, null, 2);
            } catch (error) {
              output.textContent = error.message;
            }
          }));
        }
        $('#raw').showModal();
      })];
  }), 'Aucun événement correspondant');
}

function paintMetrics() {
  const recent = events.filter(record => Date.now() - new Date(record.observedAt) <= 60000);
  const configured = recent.filter(record => record.payload.eventType === 'ServiceConfigure');
  const errors = recent.filter(record => /Echouee|Indeterminee/.test(record.payload.eventType));
  const samples = events.map(record => record.payload).filter(p => p.eventType === 'ServiceConfigure'
    && p.acceptedAt && (p.configuredAt || p.activatedAt));
  const perDrone = new Map();
  for (const item of samples) {
    const key = item.commandeId + '/' + item.droneId;
    const elapsed = new Date(item.configuredAt ?? item.activatedAt) - new Date(item.acceptedAt);
    if (Number.isFinite(elapsed) && elapsed >= 0) perDrone.set(key, Math.max(perDrone.get(key) ?? 0, elapsed));
  }
  const times = [...perDrone.values()].sort((a,b) => a-b);
  const order = projection && data.orders[projection.ordreId];
  stats($('#metrics'), [
    ['Messages reçus · session', received], ['Messages observés/s · 60 s', (recent.length / 60).toFixed(2)],
    ['Services configurés/s · 60 s', (configured.length / 60).toFixed(2)], ['Échecs/indéterminés · 60 s', errors.length],
    ['P95 drone · services observés (' + times.length + ')', ms(times[Math.ceil(times.length * .95) - 1])],
    ['Dernier aller-retour HTTP suivi', ms(order?.roundTrip)],
    ['Acceptation UC-17', ms(order?.submittedAt && projection?.acceptedAt
      ? new Date(projection.acceptedAt) - new Date(order.submittedAt) : undefined)],
    ['Acceptation → première configuration', ms(projection?.firstConfiguredAt && projection?.acceptedAt
      ? new Date(projection.firstConfiguredAt) - new Date(projection.acceptedAt) : undefined)],
    ['Durée totale de l’ordre suivi', ms(projection?.completedAt && projection?.acceptedAt
      ? new Date(projection.completedAt) - new Date(projection.acceptedAt) : undefined)]
  ]);
}

for (const [template, containers] of Object.entries({
  order: ['demo-order', 'commands-order'],
  projection: ['demo-projection', 'track-projection', 'network-projection'],
  events: ['demo-events', 'all-events']
})) for (const container of containers) $('#' + container).append($('#' + template + '-template').content.cloneNode(true));

onForm('#login-form', async payload => {
  try { connected((await request('/demo/session', 'POST', payload)).body); }
  finally { $('#login-form').elements.secret.value = ''; }
});
$('#logout').onclick = () => run(async () => { await request('/demo/session', 'DELETE'); disconnect(); });
onForm('#drone-create', async payload => {
  rememberDrone((await request(DRONE, 'POST', payload)).body);
  paintDrones();
  $('#drone-create').reset();
  notice('Drone enregistré.');
});
onForm('#drone-find', ({id}) => readDrone(id));
onForm('#drone-batch', async ({size}) => {
  const result = await createBatch(Number(size), $('#batch-progress'));
  if (result.failures.length) throw new Error(result.failures[0]);
});
$('#drone-search').oninput = paintDrones;
$('#drone-status').onchange = paintDrones;
$('#select-drones').onclick = () => {
  const results = filteredDrones();
  const remove = results.every(drone => selected.has(drone.droneId));
  results.forEach(drone => remove ? selected.delete(drone.droneId) : selected.add(drone.droneId));
  paintDrones();
};
const createFleet = async (nom, droneIds) =>
  rememberFleet((await request(FLEET, 'POST', {nom, droneIds})).body);
onForm('#demo-form', async ({nom}) => {
  const status = $('#demo-progress');
  const {created, failures} = await createBatch(10, status);
  created.forEach(id => selected.add(id));
  showSelection();
  if (failures.length) throw new Error('Création du lot incomplète · ' + failures[0]);
  await createFleet(nom, created);
  status.textContent = 'Flotte créée · 10 drones enregistrés.';
});
onForm('#fleet-create', ({nom, ids: explicit}) => createFleet(nom, [...new Set([...selected, ...ids(explicit)])]));
onForm('#fleet-find', async ({id}) => rememberFleet((await request(FLEET + '/' + segment(id))).body));
for (const el of [$('#fleet-select'), $('#demo-fleet')]) el.onchange = () => {
  if (el.value) run(async () => rememberFleet((await request(FLEET + '/' + segment(el.value))).body));
};
onForm('#membership', async ({id}, submitter) => {
  const base = FLEET + '/' + currentFleet;
  await request(base + '/drones/' + segment(id), submitter?.value || 'PUT');
  rememberFleet((await request(base)).body);
});
onForm('#order-find', ({id}) => readOrder(id));
onForm('#lifecycle', async ({ids: targets, motif}, submitter) => {
  const action = submitter?.value || 'reprise';
  if (action === 'annulation' && !window.confirm('Envoyer la demande d’annulation ?')) return;
  const response = await request(ORDER + '/' + currentOrder + '/' + action, 'POST',
    {elementIds: ids(targets), motif: motif || null}, crypto.randomUUID());
  $('#cycle-response').textContent = 'HTTP ' + response.status + '\n' + JSON.stringify(response.body, null, 2);
  $('#cycle-response').hidden = false;
  await readOrder(currentOrder);
});
onForm('#track-form', ({fleet, order}) => track(fleet.trim(), order.trim(), 'suivi'));
for (const form of $$('.submit-order')) {
  form.onsubmit = event => { event.preventDefault(); run(() => submitOrder(form, false), form); };
  $('.retry-order', form).onclick = () => run(() => submitOrder(form, true), form);
}
for (const panel of $$('.projection')) {
  $('.config-filter', panel).onchange = event => { target.config = event.target.value; target.page = 0; restartPolling(); };
  $('.ready-filter', panel).onchange = event => { target.ready = event.target.value; target.page = 0; restartPolling(); };
  $('.previous', panel).onclick = () => { target.page--; restartPolling(); };
  $('.next', panel).onclick = () => { target.page++; restartPolling(); };
}
$$('.event-filters input').forEach(input => input.oninput = scheduleEvents);
addEventListener('hashchange', navigate);
document.addEventListener('visibilitychange', restartPolling);
request('/demo/session').then(result => connected(result.body)).catch(() => navigate());
