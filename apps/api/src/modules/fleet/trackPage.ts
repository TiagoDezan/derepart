/**
 * The page a recipient opens from the driver's message. One static page for every link: it reads
 * the token from its own address and asks /api/track. The map (and its servers) is only loaded
 * when there is a driver to show on it.
 */
const MAP = 'https://cdn.jsdelivr.net/npm/maplibre-gl@5.24.2/dist/maplibre-gl';
const MAP_JS = 'sha256-6ZgdNFWrBbxJPxG37BYUjURFM1ci3B9I7/uKvM+Jbbk=';
const MAP_CSS = 'sha256-qx5w1Z7EBGW65+cDDaLzzPKBM/1QLmK9WY7vut/XpzI=';

const TEXTS = {
  es: { planned: 'Tu entrega está preparada', on_route: 'Tu repartidor está en ruta', next: 'Eres la próxima parada', delivered: 'Entregado', failed: 'No se ha podido entregar', eta: 'Llegada aproximada', before0: 'Va hacia tu dirección', before1: 'Queda 1 parada antes de la tuya', before: 'Quedan {n} paradas antes de la tuya', at: 'a las {t}', day: 'Prevista para el {d}', by: 'Reparte {n}', ask: 'Ponte en contacto con la empresa para saber qué ha pasado.', gone: 'Este enlace ya no está disponible', goneText: 'Los enlaces de seguimiento caducan después de la entrega.', offline: 'Sin conexión. Lo intentamos de nuevo…', privacy: 'Privacidad' },
  pt: { planned: 'A sua entrega está preparada', on_route: 'O seu entregador está em rota', next: 'Você é a próxima parada', delivered: 'Entregue', failed: 'Não foi possível entregar', eta: 'Chegada aproximada', before0: 'A caminho do seu endereço', before1: 'Falta 1 parada antes da sua', before: 'Faltam {n} paradas antes da sua', at: 'às {t}', day: 'Prevista para {d}', by: 'Entregador: {n}', ask: 'Entre em contato com a empresa para saber o que aconteceu.', gone: 'Este link já não está disponível', goneText: 'Os links de acompanhamento expiram depois da entrega.', offline: 'Sem conexão. Tentando de novo…', privacy: 'Privacidade' },
  en: { planned: 'Your delivery is ready', on_route: 'Your driver is on the road', next: 'You are the next stop', delivered: 'Delivered', failed: 'It could not be delivered', eta: 'Estimated arrival', before0: 'On the way to your address', before1: '1 stop before yours', before: '{n} stops before yours', at: 'at {t}', day: 'Planned for {d}', by: 'Your driver is {n}', ask: 'Contact the company to find out what happened.', gone: 'This link is no longer available', goneText: 'Tracking links expire after the delivery.', offline: 'No connection. Trying again…', privacy: 'Privacy' },
  fr: { planned: 'Votre livraison est prête', on_route: 'Votre livreur est en tournée', next: 'Vous êtes le prochain arrêt', delivered: 'Livré', failed: 'La livraison n’a pas pu être effectuée', eta: 'Arrivée estimée', before0: 'En route vers votre adresse', before1: '1 arrêt avant le vôtre', before: '{n} arrêts avant le vôtre', at: 'à {t}', day: 'Prévue le {d}', by: 'Votre livreur : {n}', ask: 'Contactez l’entreprise pour savoir ce qui s’est passé.', gone: 'Ce lien n’est plus disponible', goneText: 'Les liens de suivi expirent après la livraison.', offline: 'Pas de connexion. Nouvel essai…', privacy: 'Confidentialité' },
  it: { planned: 'La tua consegna è pronta', on_route: 'Il tuo corriere è in viaggio', next: 'Sei la prossima fermata', delivered: 'Consegnato', failed: 'Consegna non riuscita', eta: 'Arrivo previsto', before0: 'Sta arrivando al tuo indirizzo', before1: '1 fermata prima della tua', before: '{n} fermate prima della tua', at: 'alle {t}', day: 'Prevista per il {d}', by: 'Il tuo corriere: {n}', ask: 'Contatta l’azienda per sapere cosa è successo.', gone: 'Questo link non è più disponibile', goneText: 'I link di tracciamento scadono dopo la consegna.', offline: 'Nessuna connessione. Riprovo…', privacy: 'Privacy' },
  de: { planned: 'Ihre Lieferung ist vorbereitet', on_route: 'Ihr Paketbote ist unterwegs', next: 'Sie sind der nächste Stopp', delivered: 'Zugestellt', failed: 'Zustellung nicht möglich', eta: 'Voraussichtliche Ankunft', before0: 'Unterwegs zu Ihrer Adresse', before1: 'Noch 1 Stopp vor Ihrem', before: 'Noch {n} Stopps vor Ihrem', at: 'um {t}', day: 'Geplant für {d}', by: 'Ihr Paketbote: {n}', ask: 'Fragen Sie das Unternehmen, was passiert ist.', gone: 'Dieser Link ist nicht mehr verfügbar', goneText: 'Sendungslinks laufen nach der Zustellung ab.', offline: 'Keine Verbindung. Neuer Versuch…', privacy: 'Datenschutz' },
};

/** Runs in the recipient's browser. Everything that comes from the server is written as text, never as HTML. */
const SCRIPT = `
const T = ${JSON.stringify(TEXTS)};
const lang = (navigator.languages || [navigator.language]).map((l) => l.slice(0, 2)).find((l) => T[l]) || 'es';
const t = T[lang];
document.documentElement.lang = lang;
const $ = (id) => document.getElementById(id);
const show = (id, text) => { $(id).textContent = text || ''; $(id).hidden = !text; };
const zone = { timeZone: 'Europe/Madrid' };
const clock = (iso) => new Date(iso).toLocaleTimeString(lang, { ...zone, hour: '2-digit', minute: '2-digit' });
const today = () => new Date().toLocaleDateString('en-CA', zone);
const fill = (s, v) => s.replace(/\\{.\\}/, v);
const dark = matchMedia('(prefers-color-scheme: dark)').matches;
show('privacy', t.privacy);
let map, van, timer;

function load() {
  return new Promise((ok, no) => {
    const css = Object.assign(document.createElement('link'), { rel: 'stylesheet', href: '${MAP}.css', integrity: '${MAP_CSS}', crossOrigin: 'anonymous' });
    const js = Object.assign(document.createElement('script'), { src: '${MAP}.js', integrity: '${MAP_JS}', crossOrigin: 'anonymous', onload: ok, onerror: no });
    document.head.append(css, js);
  });
}
const pin = (className) => Object.assign(document.createElement('div'), { className });

let loading;
async function draw(d) {
  $('map').hidden = !(d.position && d.door);
  if ($('map').hidden) return;
  loading = loading || load();
  try { await loading; } catch { loading = null; $('map').hidden = true; return; }
  const at = [d.position.lng, d.position.lat];
  const door = [d.door.lng, d.door.lat];
  const bounds = new maplibregl.LngLatBounds(at, at).extend(door);
  const fit = { padding: 60, maxZoom: 15 };
  if (!map) {
    map = new maplibregl.Map({ container: 'map', style: 'https://tiles.openfreemap.org/styles/' + (dark ? 'dark' : 'positron'), bounds, fitBoundsOptions: fit, attributionControl: { compact: true }, cooperativeGestures: false });
    new maplibregl.Marker({ element: pin('door') }).setLngLat(door).addTo(map);
    van = new maplibregl.Marker({ element: pin('van') }).setLngLat(at).addTo(map);
  } else {
    van.setLngLat(at);
    map.fitBounds(bounds, { ...fit, duration: 800 });
  }
}

function render(d) {
  document.body.dataset.status = d.status;
  show('company', d.company);
  show('title', t[d.status]);
  const open = ['planned', 'on_route', 'next'].includes(d.status);
  const isToday = d.day === today();
  const eta = open && d.etaAt && (d.status !== 'planned' || isToday);
  show('etaLabel', eta ? t.eta : '');
  show('eta', eta ? clock(d.etaAt) : d.status === 'delivered' && d.deliveredAt ? fill(t.at, clock(d.deliveredAt)) : '');
  const n = d.stopsBefore;
  show('detail',
    d.status === 'failed' ? t.ask
    : d.status === 'planned' ? (d.day && !isToday ? fill(t.day, new Date(d.day + 'T12:00:00Z').toLocaleDateString(lang, { weekday: 'long', day: 'numeric', month: 'long' })) : '')
    : n === null ? '' : n === 0 ? t.before0 : n === 1 ? t.before1 : fill(t.before, n));
  show('driver', open && d.driver ? fill(t.by, d.driver) : '');
  draw(d);
  return open;
}

async function refresh() {
  clearTimeout(timer);
  let wait = 20000;
  try {
    const r = await fetch('/api/track/' + location.pathname.split('/').pop(), { cache: 'no-store' });
    if (r.status === 404) {
      ['company', 'eta', 'etaLabel', 'driver'].forEach((id) => show(id, ''));
      $('map').hidden = true;
      document.body.dataset.status = 'gone';
      show('title', t.gone); show('detail', t.goneText); show('note', '');
      return;
    }
    if (!r.ok) throw 0;
    show('note', '');
    if (!render(await r.json())) wait = 300000;
  } catch { show('note', t.offline); }
  if (!document.hidden) timer = setTimeout(refresh, wait);
}
document.addEventListener('visibilitychange', () => (document.hidden ? clearTimeout(timer) : refresh()));
refresh();
`;

const STYLE = `
:root { color-scheme: light dark; --bg: #f4f6f5; --card: #fff; --ink: #0e1a1f; --muted: #5a6670; --line: #e3e8e6; --primary: #0b7a55; --danger: #c42b1c; }
@media (prefers-color-scheme: dark) { :root { --bg: #0a0f12; --card: #141b20; --ink: #f1f5f4; --muted: #93a1a8; --line: #222c33; --primary: #3ddc97; --danger: #fca5a5; } }
* { box-sizing: border-box; }
body { margin: 0; min-height: 100dvh; display: flex; flex-direction: column; background: var(--bg); color: var(--ink); font: 17px/1.45 system-ui, sans-serif; }
main { width: 100%; max-width: 480px; margin: 0 auto; padding: 24px 16px; flex: 1; display: flex; flex-direction: column; gap: 16px; }
p, h1 { margin: 0; overflow-wrap: anywhere; }
#company { font-weight: 600; color: var(--muted); }
section { background: var(--card); border: 1px solid var(--line); border-radius: 20px; padding: 20px; display: grid; gap: 4px; }
h1 { font-size: 24px; line-height: 1.2; }
#etaLabel { margin-top: 14px; color: var(--muted); font-size: 15px; }
#eta { font-size: 44px; line-height: 1.1; font-weight: 700; color: var(--primary); font-variant-numeric: tabular-nums; }
[data-status=delivered] h1 { color: var(--primary); }
[data-status=delivered] #eta { font-size: 24px; color: var(--ink); }
[data-status=failed] h1 { color: var(--danger); }
#detail, #driver, #note { color: var(--muted); }
#map { height: 46vh; min-height: 260px; border-radius: 20px; overflow: hidden; border: 1px solid var(--line); }
[hidden] { display: none !important; }
.van, .door { width: 22px; height: 22px; border-radius: 50%; border: 3px solid #fff; box-shadow: 0 1px 6px #0006; background: #1d4ed8; }
.door { background: #0b7a55; border-radius: 6px; }
footer { text-align: center; padding: 16px; font-size: 14px; color: var(--muted); }
a { color: inherit; }
`;

export const trackPage = (nonce: string) => `<!doctype html>
<html lang="es">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1, viewport-fit=cover">
<meta name="robots" content="noindex, nofollow">
<title>Rutea</title>
<style>${STYLE}</style>
</head>
<body>
<main>
<p id="company" hidden></p>
<section aria-live="polite"><h1 id="title">…</h1><p id="detail" hidden></p><p id="etaLabel" hidden></p><p id="eta" hidden></p><p id="driver" hidden></p><p id="note" hidden></p></section>
<div id="map" hidden></div>
</main>
<footer>Rutea · <a id="privacy" href="https://studio.noobperdido.com/policies/rutea" rel="noreferrer">Privacidad</a></footer>
<script nonce="${nonce}">${SCRIPT}</script>
</body>
</html>`;

/** Styles are open because the map writes its own; scripts are not. */
export const trackPagePolicy = (nonce: string) =>
  [
    "default-src 'none'",
    `script-src 'nonce-${nonce}' https://cdn.jsdelivr.net/npm/maplibre-gl@5.24.2/`,
    "style-src 'unsafe-inline' https://cdn.jsdelivr.net/npm/maplibre-gl@5.24.2/",
    "img-src data: blob: https://tiles.openfreemap.org",
    "connect-src 'self' https://tiles.openfreemap.org",
    'worker-src blob:',
    "base-uri 'none'",
    "form-action 'none'",
    "frame-ancestors 'none'",
  ].join('; ');
