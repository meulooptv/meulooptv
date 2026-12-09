// Meu Loop TV — app do celular (iPhone e Android).
// Lista compartilhada pela família (Supabase), editor de trechos e controle da TV.
import { createClient } from "https://cdn.jsdelivr.net/npm/@supabase/supabase-js@2.45.4/+esm";

const cfg = window.MEULOOP_CONFIG || {};
const app = document.getElementById("app");

let sb = null;
let me = null;          // usuário (login anônimo)
let family = null;      // { id, name, join_code, is_admin, my_name }
let videos = [];
let playlists = [];
let pe = null; // rascunho do editor de sequência
let tvs = [];
let homeSig = { tvs: "", lists: "" };
let familySig = "";
let members = [];
let pendingLink = null; // link recebido pelo "Compartilhar"
let refreshTimer = null;
let pollTimer = null;

const MODES = {
  SEGMENT_INFINITE: "Repetir o trecho sem parar",
  FULL_VIDEO_INFINITE: "Repetir o vídeo inteiro",
  REPEAT_COUNT: "Repetir algumas vezes",
  PLAY_ONCE: "Tocar o trecho uma vez",
};
const STATES = {
  IDLE: "Parada",
  WAITING_PLAYER: "Abrindo o vídeo",
  PLAYING: "Repetindo",
  SEEKING: "Voltando ao início",
  LOADING: "Carregando",
  BUFFERING: "Carregando",
  PAUSED_BY_USER: "Pausada",
  LOOP_DISABLED: "Loop desligado",
  FOREIGN_VIDEO: "Outro vídeo na tela",
  DISCONNECTED: "Sem resposta do player",
  RECOVERING: "Recuperando",
  FINISHED: "Terminou",
  FAILED: "Erro",
};

// ------------------------------------------------------------ utilidades

const esc = (s) => String(s ?? "").replace(/[&<>"']/g, (c) =>
  ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[c]));

function toast(msg, error = false) {
  const t = document.getElementById("toast");
  t.textContent = msg;
  t.className = "show" + (error ? " error" : "");
  clearTimeout(toast._t);
  toast._t = setTimeout(() => { t.className = ""; }, error ? 5000 : 2600);
}

function fmt(ms, withTenths = false) {
  if (ms == null || isNaN(ms)) return "--:--";
  const neg = ms < 0;
  ms = Math.max(0, Math.round(Math.abs(ms)));
  const total = Math.floor(ms / 1000);
  const h = Math.floor(total / 3600), m = Math.floor((total % 3600) / 60), s = total % 60;
  const base = h > 0 ? `${h}:${String(m).padStart(2, "0")}:${String(s).padStart(2, "0")}` : `${m}:${String(s).padStart(2, "0")}`;
  return (neg ? "-" : "") + (withTenths ? `${base}.${Math.floor((ms % 1000) / 100)}` : base);
}

/** "2:35", "02:35.5", "155", "2m35s", "1:02:35" → ms (ou null). */
function parseTime(text) {
  const s = String(text || "").trim().toLowerCase().replace(",", ".").replace(/\s/g, "");
  if (!s) return null;
  if (/[hms]/.test(s)) {
    const m = s.match(/^(?:(\d+)h)?(?:(\d+)m)?(?:(\d+(?:\.\d+)?)s)?$/);
    if (!m || !m[0]) return null;
    return (+(m[1] || 0)) * 3600000 + (+(m[2] || 0)) * 60000 + Math.round((+(m[3] || 0)) * 1000);
  }
  const parts = s.split(":");
  if (parts.length > 3 || parts.some((p) => p === "")) return null;
  const sec = Number(parts[parts.length - 1]);
  if (isNaN(sec) || sec < 0 || (parts.length > 1 && sec >= 60)) return null;
  const ints = parts.slice(0, -1).map(Number);
  if (ints.some((v) => !Number.isInteger(v) || v < 0)) return null;
  if (parts.length === 3 && ints[1] >= 60) return null;
  let total = Math.round(sec * 1000);
  if (parts.length === 2) total += ints[0] * 60000;
  if (parts.length === 3) total += ints[0] * 3600000 + ints[1] * 60000;
  return total;
}

const ID_RE = /^[A-Za-z0-9_-]{11}$/;

function extractId(text) {
  const t = String(text || "").trim();
  if (ID_RE.test(t)) return t;
  const m = t.match(/(?:youtube(?:-nocookie)?\.com\/(?:watch\?(?:[^#\s]*&)?v=|shorts\/|embed\/|live\/|v\/)|youtu\.be\/)([A-Za-z0-9_-]{11})/i);
  return m ? m[1] : null;
}

function extractStartMs(text) {
  const m = String(text || "").match(/[?&](?:t|start)=([0-9hms.]+)/i);
  if (!m) return null;
  const v = /^\d+$/.test(m[1]) ? `${m[1]}s` : m[1];
  return parseTime(v);
}

function findLinkIn(...texts) {
  for (const t of texts) {
    if (!t) continue;
    const url = String(t).match(/https?:\/\/\S+/);
    const candidate = url ? url[0] : t;
    if (extractId(candidate)) return candidate;
  }
  return null;
}

const thumb = (id) => `https://i.ytimg.com/vi/${id}/mqdefault.jpg`;

function segmentLabel(v) {
  if (v.mode === "FULL_VIDEO_INFINITE") return "vídeo inteiro";
  const end = v.end_ms == null ? "fim" : fmt(v.end_ms);
  const len = v.end_ms == null ? "" : ` · ${Math.round((v.end_ms - v.start_ms) / 1000)} s`;
  return `${fmt(v.start_ms)} → ${end}${len}`;
}

function friendlyError(e) {
  const msg = (e && (e.message || e.error_description)) || String(e);
  if (/Failed to fetch|NetworkError|Load failed/i.test(msg)) return "Sem conexão com a internet.";
  return msg;
}

function tvOnline(tv) {
  return tv && tv.updated_at && Date.now() - new Date(tv.updated_at).getTime() < 45000;
}

// ------------------------------------------------------------ início

function readIncoming() {
  const params = new URLSearchParams(location.search);
  const link = findLinkIn(params.get("url"), params.get("text"), params.get("title"), params.get("link"));
  if (link) pendingLink = link;
  const hash = location.hash;
  const code = (hash.match(/[#&]c=([A-Za-z0-9-]+)/) || [])[1] || params.get("c");
  if (params.toString() || code) history.replaceState(null, "", location.pathname);
  return code || null;
}

async function boot() {
  const inviteCode = readIncoming();
  if (!cfg.supabaseUrl || !cfg.supabaseKey) {
    app.innerHTML = `<div class="card"><h1>Meu Loop TV</h1><p class="muted">A nuvem ainda não foi configurada (config.js).</p></div>`;
    return;
  }
  sb = createClient(cfg.supabaseUrl, cfg.supabaseKey, {
    auth: { persistSession: true, autoRefreshToken: true, storageKey: "meulooptv-auth" },
  });
  try {
    let { data: { session } } = await sb.auth.getSession();
    if (!session) {
      const { data, error } = await sb.auth.signInAnonymously();
      if (error) throw error;
      session = data.session;
    }
    me = session.user;
    await loadFamily();
  } catch (e) {
    app.innerHTML = `<div class="card"><h1>Meu Loop TV</h1><p>Não foi possível conectar.</p>
      <p class="muted">${esc(friendlyError(e))}</p><button class="primary big" onclick="location.reload()">Tentar de novo</button></div>`;
    return;
  }
  if (!family) {
    renderJoin(inviteCode);
    return;
  }
  await startSession();
}

async function loadFamily() {
  const { data, error } = await sb.rpc("family_info");
  if (error) throw error;
  family = data || null;
}

let sessionStarted = false;

async function startSession() {
  await refreshAll();
  if (!sessionStarted) {
    sessionStarted = true;
    subscribe();
    window.addEventListener("hashchange", route);
    document.addEventListener("visibilitychange", () => { if (!document.hidden && family) refreshAll(); });
    pollTimer = setInterval(() => { if (!document.hidden && family) refreshAll(); }, 20000);
  }
  if (pendingLink) {
    location.hash = "#/novo";
  }
  route();
}

async function refreshAll() {
  const [v, t, m, p] = await Promise.all([
    sb.from("videos").select("*").order("favorite", { ascending: false }).order("position").order("created_at"),
    sb.from("tv_status").select("*").order("name"),
    sb.from("members").select("user_id, display_name, kind, is_admin, created_at").order("created_at"),
    sb.from("playlists").select("*").order("position").order("created_at"),
  ]);
  if (v.error || t.error || m.error || p.error) {
    const err = v.error || t.error || m.error || p.error;
    toast(friendlyError(err), true);
    return;
  }
  videos = v.data;
  tvs = t.data;
  members = m.data;
  playlists = p.data;
  if (!members.some((x) => x.user_id === me.id)) {
    // Fui removido da família.
    family = null;
    renderJoin(null, "Este celular foi removido da família. Entre de novo com o código.");
    return;
  }
  // Só redesenha o que mudou (evita a tela "piscando").
  const r = currentRoute();
  if (r.name === "home") renderHome();
  if (r.name === "familia") {
    const sig = JSON.stringify(members);
    if (sig !== familySig) renderFamily();
  }
}

function subscribe() {
  const debounced = () => {
    clearTimeout(refreshTimer);
    refreshTimer = setTimeout(refreshAll, 300);
  };
  sb.channel("familia")
    .on("postgres_changes", { event: "*", schema: "public", table: "videos" }, debounced)
    .on("postgres_changes", { event: "*", schema: "public", table: "tv_status" }, debounced)
    .on("postgres_changes", { event: "*", schema: "public", table: "playlists" }, debounced)
    .subscribe();
}

// ------------------------------------------------------------ rotas

function currentRoute() {
  const h = location.hash || "#/";
  if (h.startsWith("#/editar/")) return { name: "editor", id: decodeURIComponent(h.slice(9)) };
  if (h.startsWith("#/novo")) return { name: "editor", id: null };
  if (h.startsWith("#/sequencia/")) {
    const id = decodeURIComponent(h.slice(12));
    return { name: "sequencia", id: id === "nova" ? null : id };
  }
  if (h.startsWith("#/familia")) return { name: "familia" };
  if (h.startsWith("#/tv")) return { name: "tv" };
  return { name: "home" };
}

function route() {
  if (!family) return;
  stopEditorPlayer();
  const r = currentRoute();
  window.scrollTo(0, 0);
  app.dataset.view = "";
  if (r.name !== "sequencia") pe = null; // saiu do editor sem salvar: descarta o rascunho
  if (r.name === "editor") renderEditor(r.id);
  else if (r.name === "sequencia") renderPlaylistEditor(r.id);
  else if (r.name === "familia") renderFamily();
  else if (r.name === "tv") renderPairTv();
  else renderHome();
}

const go = (hash) => { location.hash = hash; };

// ------------------------------------------------------------ entrar / criar família

function renderJoin(code, notice) {
  app.innerHTML = `
    <div class="topbar"><img src="icons/icon-192.png" alt=""><div class="title"><h1>Meu Loop TV</h1>
      <div class="muted">Lista de vídeos da família</div></div></div>
    ${notice ? `<div class="card" style="border:1px solid var(--warn)">${esc(notice)}</div>` : ""}
    <div class="card stack">
      <h2 style="margin-top:0">Entrar na família</h2>
      <label for="jcode">Código de convite</label>
      <input id="jcode" autocomplete="off" autocapitalize="characters" placeholder="ex.: K7QX2M9PRA" value="${esc(code || "")}">
      <label for="jname">Seu nome</label>
      <input id="jname" autocomplete="name" placeholder="ex.: Ana (babá)">
      <button class="primary big" id="jbtn">Entrar</button>
    </div>
    <div class="card">
      <details>
        <summary class="muted">Primeiro acesso? Criar a família</summary>
        <div class="stack" style="margin-top:10px">
          <p class="small muted">Faça isso só uma vez, no celular de quem vai administrar. Depois convide os outros pelo código.</p>
          <label for="fname">Nome da família</label>
          <input id="fname" placeholder="ex.: Família Freitag">
          <label for="aname">Seu nome</label>
          <input id="aname" placeholder="ex.: Marcos">
          <button class="big" id="cbtn">Criar a família</button>
        </div>
      </details>
    </div>`;
  document.getElementById("jbtn").onclick = async () => {
    const c = document.getElementById("jcode").value.trim();
    const n = document.getElementById("jname").value.trim();
    if (!c) return toast("Digite o código de convite.", true);
    if (!n) return toast("Digite o seu nome.", true);
    const { error } = await sb.rpc("join_family", { p_code: c, p_display_name: n });
    if (error) return toast(friendlyError(error), true);
    await loadFamily();
    toast(`Bem-vindo(a) à ${family.name}!`);
    await startSession();
  };
  document.getElementById("cbtn").onclick = async () => {
    const f = document.getElementById("fname").value.trim();
    const n = document.getElementById("aname").value.trim();
    if (!n) return toast("Digite o seu nome.", true);
    const { error } = await sb.rpc("create_family", { p_family_name: f, p_display_name: n });
    if (error) return toast(friendlyError(error), true);
    await loadFamily();
    toast("Família criada! Agora conecte a TV e convide os outros.");
    location.hash = "#/familia";
    await startSession();
  };
}

// ------------------------------------------------------------ tela principal

function renderHome() {
  if (app.dataset.view !== "home") {
    app.dataset.view = "home";
    homeSig = { tvs: "", lists: "" };
    app.innerHTML = `
      <div class="topbar">
        <img src="icons/icon-192.png" alt="">
        <div class="title"><h1>Meu Loop TV</h1><div class="muted">${esc(family.name)}</div></div>
        <button class="icon" aria-label="Família e ajustes" onclick="location.hash='#/familia'">⚙︎</button>
      </div>
      <div id="tvs"></div>
      <div class="row" style="margin:6px 0 4px">
        <button class="primary grow" style="min-height:52px" id="addBtn">＋ Adicionar vídeo</button>
        <button id="pasteBtn" style="min-height:52px">📋 Colar link</button>
      </div>
      <div id="lists"></div>`;
    document.getElementById("addBtn").onclick = () => go("#/novo");
    document.getElementById("pasteBtn").onclick = pasteAndAdd;
  }
  const tvHtml = renderTvs();
  if (tvHtml !== homeSig.tvs) {
    homeSig.tvs = tvHtml;
    const box = document.getElementById("tvs");
    box.innerHTML = tvHtml;
    box.querySelectorAll("[data-cmd]").forEach((b) => { b.onclick = () => sendCommand(b.dataset.cmd, null, b.dataset.tv); });
    box.querySelectorAll("[data-target]").forEach((b) => {
      b.onclick = () => {
        setTarget(b.dataset.target);
        homeSig.tvs = "";
        renderHome();
        const t = tvs.find((x) => x.tv_id === b.dataset.target);
        toast(t ? `Os vídeos vão tocar na ${t.name}.` : "Os vídeos vão tocar em todas as TVs.");
      };
    });
  }
  const listHtml = renderLists();
  if (listHtml !== homeSig.lists) {
    homeSig.lists = listHtml;
    const box = document.getElementById("lists");
    box.innerHTML = listHtml;
    box.querySelectorAll("[data-act]").forEach((b) => { b.onclick = () => videoAction(b.dataset.act, b.dataset.id); });
    box.querySelectorAll("[data-pact]").forEach((b) => { b.onclick = () => playlistAction(b.dataset.pact, b.dataset.id); });
    const np = document.getElementById("newSeq");
    if (np) np.onclick = () => go("#/sequencia/nova");
  }
}

function renderLists() {
  const visible = videos.filter((v) => v.visible);
  const hidden = videos.filter((v) => !v.visible);
  return `
    <h2>Sequências (${playlists.length})</h2>
    ${playlists.length ? playlists.map(renderPlaylist).join("") : `<div class="card small muted">Uma sequência toca vários vídeos, um depois do outro, e recomeça sem parar.</div>`}
    <button class="big" id="newSeq" style="margin-bottom:6px">🔁 Nova sequência</button>
    <h2>Aparecem na TV (${visible.length})</h2>
    ${visible.length ? visible.map(renderVideo).join("") : `<div class="card muted">Nenhum vídeo ainda. Toque em “Adicionar vídeo”.</div>`}
    ${hidden.length ? `<h2>Escondidos (${hidden.length})</h2><p class="small muted">Não aparecem para ele na TV, mas ficam guardados.</p>${hidden.map(renderVideo).join("")}` : ""}`;
}

function playlistVideos(pl) {
  return (pl.video_ids || []).map((id) => videos.find((v) => v.id === id)).filter(Boolean);
}

function renderPlaylist(pl) {
  const items = playlistVideos(pl);
  const playable = items.filter((v) => v.visible);
  const names = items.map((v) => esc(v.title || "vídeo") + (v.visible ? "" : " (escondido)")).join(" → ");
  return `<div class="card video ${pl.visible ? "" : "hidden-for-kid"}">
    <img class="thumb" loading="lazy" src="${items[0] ? thumb(items[0].youtube_id) : "icons/icon-192.png"}" alt="">
    <div>
      <div class="name">🔁 ${esc(pl.title || "Sequência")}</div>
      <div class="meta">${playable.length} vídeo${playable.length === 1 ? "" : "s"} em loop</div>
      <div class="meta">${names || "vazia"}</div>
    </div>
    <div class="actions">
      <button class="primary" data-pact="play" data-id="${pl.id}">▶ Tocar na TV</button>
      <button data-pact="edit" data-id="${pl.id}" aria-label="Editar">✎</button>
      <button data-pact="toggle" data-id="${pl.id}" aria-label="${pl.visible ? "Esconder da TV" : "Mostrar na TV"}">${pl.visible ? "🙈" : "👁"}</button>
      <span></span>
    </div>
  </div>`;
}

async function playlistAction(act, id) {
  const pl = playlists.find((x) => x.id === id);
  if (!pl) return;
  if (act === "play") {
    if (!playlistVideos(pl).some((v) => v.visible)) return toast("Essa sequência não tem vídeos visíveis.", true);
    return sendCommand("PLAY_PLAYLIST", null, null, id);
  }
  if (act === "edit") return go(`#/sequencia/${encodeURIComponent(id)}`);
  if (act === "toggle") {
    pl.visible = !pl.visible;
    renderHome();
    const { error } = await sb.from("playlists").update({ visible: pl.visible }).eq("id", id);
    if (error) toast(friendlyError(error), true);
    else toast(pl.visible ? "A sequência aparece na TV." : "Sequência escondida da TV.");
  }
}

// Com mais de uma TV, cada celular escolhe onde "Tocar na TV" vai tocar (fica lembrado).
function targetTvId() {
  if (tvs.length === 1) return tvs[0].tv_id;
  let saved = null;
  try { saved = localStorage.getItem("mlt_target"); } catch (e) {}
  if (saved === "all") return null;
  if (saved && tvs.some((t) => t.tv_id === saved)) return saved;
  const online = tvs.find((t) => tvOnline(t));
  return (online || tvs[0]).tv_id;
}

function setTarget(id) {
  try { localStorage.setItem("mlt_target", id); } catch (e) {}
}

function renderTargetPicker() {
  if (tvs.length < 2) return "";
  const target = targetTvId();
  const chip = (id, label, on) =>
    `<button class="chip ${on ? "on" : ""}" data-target="${id}">${label}</button>`;
  return `<div class="targets"><span class="small muted">Tocar em:</span>
    ${tvs.map((t) => chip(t.tv_id, `<span class="dot ${tvOnline(t) ? "on" : "off"}"></span>${esc(t.name)}`, target === t.tv_id)).join("")}
    ${chip("all", "Todas", target === null)}</div>`;
}

function renderTvs() {
  if (!tvs.length) {
    return `<div class="card tv"><div class="state"><span class="dot"></span><b>Nenhuma TV conectada</b></div>
      <p class="small muted">Abra o Meu Loop TV na TV: ela mostra um código de 6 números.</p>
      <button onclick="location.hash='#/tv'">📺 Conectar a TV</button></div>`;
  }
  return renderTargetPicker() + tvs.map((tv) => {
    const online = tvOnline(tv);
    const v = videos.find((x) => x.id === tv.video_id);
    const state = STATES[tv.state] || tv.state;
    const detail = online
      ? `${esc(state)}${v ? ` · <b>${esc(v.title || "vídeo")}</b>` : ""}${tv.completed_loops ? ` · ${tv.completed_loops} voltas` : ""}`
      : "Desligada ou com o app fechado";
    return `<div class="card tv">
      <div class="state"><span class="dot ${online ? "on" : "off"}"></span><b>${esc(tv.name)}</b></div>
      <div class="small muted">${detail}</div>
      <div class="controls">
        <button data-cmd="PAUSE" data-tv="${tv.tv_id}"><span>⏸</span>Pausar</button>
        <button data-cmd="RESUME" data-tv="${tv.tv_id}"><span>▶</span>Continuar</button>
        <button data-cmd="RESTART" data-tv="${tv.tv_id}"><span>⟲</span>Reiniciar</button>
        <button data-cmd="STOP" data-tv="${tv.tv_id}"><span>⏹</span>Parar</button>
      </div></div>`;
  }).join("");
}

function renderVideo(v) {
  return `<div class="card video ${v.visible ? "" : "hidden-for-kid"}">
    <img class="thumb" loading="lazy" src="${thumb(v.youtube_id)}" alt="">
    <div>
      <div class="name">${v.favorite ? "⭐ " : ""}${esc(v.title || "Sem nome")}</div>
      <div class="meta">${esc(segmentLabel(v))}</div>
      <div class="meta">${esc(MODES[v.mode] || v.mode)}${v.mode === "REPEAT_COUNT" ? ` (${v.repeat_count}×)` : ""}${v.engine === "EMBEDDED" ? '<span class="badge">player do app</span>' : ""}</div>
    </div>
    <div class="actions">
      <button class="primary" data-act="play" data-id="${v.id}">▶ Tocar na TV</button>
      <button data-act="edit" data-id="${v.id}" aria-label="Editar">✎</button>
      <button data-act="toggle" data-id="${v.id}" aria-label="${v.visible ? "Esconder da TV" : "Mostrar na TV"}">${v.visible ? "🙈" : "👁"}</button>
      <button data-act="fav" data-id="${v.id}" aria-label="Favorito">${v.favorite ? "★" : "☆"}</button>
    </div>
  </div>`;
}

async function videoAction(act, id) {
  const v = videos.find((x) => x.id === id);
  if (!v) return;
  if (act === "play") return sendCommand("PLAY_VIDEO", id);
  if (act === "edit") return go(`#/editar/${encodeURIComponent(id)}`);
  const patch = act === "toggle" ? { visible: !v.visible } : { favorite: !v.favorite };
  Object.assign(v, patch);
  renderHome();
  const { error } = await sb.from("videos").update(patch).eq("id", id);
  if (error) toast(friendlyError(error), true);
  else if (act === "toggle") toast(patch.visible ? "Agora aparece na TV." : "Escondido da TV.");
}

async function sendCommand(command, videoId = null, tvId = null, playlistId = null) {
  if (!tvs.length) {
    toast("Conecte a TV primeiro.", true);
    return go("#/tv");
  }
  const target = tvId || targetTvId();
  const row = { command, video_id: videoId, tv_id: target };
  if (playlistId) row.playlist_id = playlistId;
  const { error } = await sb.from("tv_commands").insert(row);
  if (error) return toast(friendlyError(error), true);
  const tv = tvs.find((t) => t.tv_id === target);
  const offline = tv && !tvOnline(tv);
  const name = tv && tvs.length > 1 ? ` (${tv.name})` : target === null && tvs.length > 1 ? " (todas)" : "";
  toast(offline ? `Enviado${name}. A TV parece desligada: o comando vale por 2 minutos.` : `Enviado para a TV${name}.`);
}

async function pasteAndAdd() {
  try {
    const text = await navigator.clipboard.readText();
    const link = findLinkIn(text);
    if (!link) return toast("A área de transferência não tem um link do YouTube.", true);
    pendingLink = link;
    go("#/novo");
  } catch (e) {
    go("#/novo");
  }
}

// ------------------------------------------------------------ editor

let yt = null;            // YT.Player
let ytReady = false;
let ytApiPromise = null;
let clockTimer = null;
let previewing = false;
let ed = null;            // estado do editor

function loadYtApi() {
  if (window.YT && window.YT.Player) return Promise.resolve();
  if (!ytApiPromise) {
    ytApiPromise = new Promise((resolve, reject) => {
      const prev = window.onYouTubeIframeAPIReady;
      window.onYouTubeIframeAPIReady = () => { if (prev) prev(); resolve(); };
      const s = document.createElement("script");
      s.src = "https://www.youtube.com/iframe_api";
      s.onerror = () => { ytApiPromise = null; reject(new Error("Não foi possível carregar o player do YouTube.")); };
      document.head.appendChild(s);
    });
  }
  return ytApiPromise;
}

function stopEditorPlayer() {
  clearInterval(clockTimer);
  clockTimer = null;
  previewing = false;
  if (yt) { try { yt.destroy(); } catch (e) { /* ignora */ } }
  yt = null;
  ytReady = false;
}

function renderEditor(id) {
  const existing = id ? videos.find((x) => x.id === id) : null;
  if (id && !existing) { toast("Vídeo não encontrado (talvez alguém tenha excluído).", true); return go("#/"); }
  const link = existing ? `https://youtu.be/${existing.youtube_id}` : (pendingLink || "");
  pendingLink = null;
  ed = {
    id: existing ? existing.id : null,
    youtubeId: existing ? existing.youtube_id : extractId(link),
    start: existing ? existing.start_ms : (extractStartMs(link) ?? 0),
    end: existing ? existing.end_ms : null,
    titleTouched: !!existing,
  };
  const v = existing || { title: "", mode: "SEGMENT_INFINITE", repeat_count: 3, engine: "OFFICIAL", visible: true, favorite: false };

  app.innerHTML = `
    <div class="topbar">
      <button class="ghost" onclick="location.hash='#/'">‹ Voltar</button>
      <div class="title"><h1 style="font-size:20px">${existing ? "Editar vídeo" : "Novo vídeo"}</h1></div>
    </div>
    <div class="card">
      <label for="elink">Link do YouTube</label>
      <div class="row"><input id="elink" class="grow" inputmode="url" autocomplete="off" placeholder="Cole o link aqui" value="${esc(link)}">
        <button id="epaste" aria-label="Colar">📋</button></div>
      <div class="player-box" style="margin-top:12px"><div id="eplayer"><div class="placeholder">Cole um link do YouTube para ver o vídeo aqui.</div></div></div>
      <div class="clock" id="eclock">--:--</div>
      <p class="small muted" style="text-align:center;margin-top:0">Toque play, e quando chegar a cena, use “Marcar”.</p>

      <div class="mark" id="mstart">
        <div class="head"><span class="muted">Início</span><span class="value" id="vstart"></span></div>
        <div class="main-actions"><button class="primary" data-mark="start">📍 Marcar início aqui</button><button data-goto="start">▶ Ir</button></div>
        <div class="nudge"><button data-nudge="start:-10000">−10s</button><button data-nudge="start:-1000">−1s</button><button data-nudge="start:1000">+1s</button><button data-nudge="start:10000">+10s</button></div>
      </div>
      <div class="mark" id="mend">
        <div class="head"><span class="muted">Fim</span><span class="value" id="vend"></span></div>
        <div class="main-actions"><button class="primary" data-mark="end">📍 Marcar fim aqui</button><button data-goto="end">▶ Ir</button></div>
        <div class="nudge"><button data-nudge="end:-10000">−10s</button><button data-nudge="end:-1000">−1s</button><button data-nudge="end:1000">+1s</button><button data-nudge="end:10000">+10s</button></div>
        <label class="check"><input type="checkbox" id="etoend" ${ed.end == null ? "checked" : ""}> Até o fim do vídeo</label>
      </div>
      <button class="big" id="epreview" style="margin-top:12px">🔁 Testar o trecho aqui no celular</button>
    </div>

    <div class="card">
      <label for="etitle">Nome (como aparece na lista)</label>
      <input id="etitle" maxlength="80" placeholder="ex.: Música do trem" value="${esc(v.title)}">
      <label for="emode">Como repetir</label>
      <select id="emode">${Object.entries(MODES).map(([k, t]) => `<option value="${k}" ${v.mode === k ? "selected" : ""}>${t}</option>`).join("")}</select>
      <div id="erepeatbox" style="${v.mode === "REPEAT_COUNT" ? "" : "display:none"}">
        <label for="erepeat">Quantas vezes</label>
        <input id="erepeat" type="number" min="1" max="999" inputmode="numeric" value="${v.repeat_count || 3}">
      </div>
      <label for="eengine">Onde tocar na TV</label>
      <select id="eengine">
        <option value="OFFICIAL" ${v.engine === "OFFICIAL" ? "selected" : ""}>App do YouTube (Premium, sem anúncios) — recomendado</option>
        <option value="EMBEDDED" ${v.engine === "EMBEDDED" ? "selected" : ""}>Player do Meu Loop (pode ter anúncios)</option>
      </select>
      <label class="check"><input type="checkbox" id="evisible" ${v.visible ? "checked" : ""}> Aparece para ele na TV</label>
      <label class="check"><input type="checkbox" id="efav" ${v.favorite ? "checked" : ""}> Favorito (fica no começo da lista)</label>
    </div>

    <div class="stack">
      <button class="primary big" id="esaveplay">💾 Salvar e tocar na TV</button>
      <button class="big" id="esave">Salvar</button>
      ${existing ? `<button class="danger big" id="edelete">Excluir este vídeo</button>` : ""}
    </div>`;

  updateMarks();
  const elink = document.getElementById("elink");
  elink.addEventListener("change", onLinkChanged);
  elink.addEventListener("paste", () => setTimeout(onLinkChanged, 50));
  document.getElementById("epaste").onclick = async () => {
    try {
      const text = await navigator.clipboard.readText();
      elink.value = findLinkIn(text) || text;
      onLinkChanged();
    } catch (e) {
      toast("Não consegui ler a área de transferência. Toque no campo e cole.", true);
    }
  };
  document.getElementById("emode").onchange = (e) => {
    document.getElementById("erepeatbox").style.display = e.target.value === "REPEAT_COUNT" ? "" : "none";
  };
  document.getElementById("etoend").onchange = (e) => {
    if (e.target.checked) ed.end = null;
    else ed.end = Math.max(ed.start + 10000, currentMs() || 0);
    updateMarks();
  };
  app.querySelectorAll("[data-mark]").forEach((b) => { b.onclick = () => mark(b.dataset.mark); });
  app.querySelectorAll("[data-goto]").forEach((b) => { b.onclick = () => gotoMark(b.dataset.goto); });
  app.querySelectorAll("[data-nudge]").forEach((b) => {
    b.onclick = () => { const [which, delta] = b.dataset.nudge.split(":"); nudge(which, Number(delta)); };
  });
  document.getElementById("epreview").onclick = togglePreview;
  document.getElementById("esave").onclick = () => save(false);
  document.getElementById("esaveplay").onclick = () => save(true);
  if (existing) document.getElementById("edelete").onclick = () => remove(existing);

  if (ed.youtubeId) setupPlayer(ed.youtubeId);
}

function onLinkChanged() {
  const id = extractId(document.getElementById("elink").value);
  if (!id) { toast("Esse não parece um link do YouTube.", true); return; }
  if (id === ed.youtubeId && yt) return;
  ed.youtubeId = id;
  const st = extractStartMs(document.getElementById("elink").value);
  if (st != null) ed.start = st;
  ed.titleTouched = document.getElementById("etitle").value.trim() !== "";
  updateMarks();
  setupPlayer(id);
}

async function setupPlayer(id) {
  stopEditorPlayer();
  const box = document.getElementById("eplayer");
  if (!box) return;
  box.innerHTML = `<div class="placeholder">Carregando o vídeo…</div>`;
  fetchTitle(id);
  try {
    await loadYtApi();
  } catch (e) {
    box.innerHTML = `<div class="placeholder">${esc(e.message)}</div>`;
    return;
  }
  if (!document.getElementById("eplayer")) return;
  box.innerHTML = `<div id="eplayerInner"></div>`;
  yt = new YT.Player("eplayerInner", {
    videoId: id,
    width: "100%",
    height: "100%",
    playerVars: { playsinline: 1, rel: 0, controls: 1, start: Math.floor((ed.start || 0) / 1000) },
    events: {
      onReady: () => { ytReady = true; },
      onError: (e) => {
        const msg = { 2: "Link inválido.", 5: "Erro do player.", 100: "Vídeo removido ou privado.",
          101: "O dono não permite tocar fora do YouTube aqui no celular — mas na TV, pelo app do YouTube, funciona.",
          150: "O dono não permite tocar fora do YouTube aqui no celular — mas na TV, pelo app do YouTube, funciona." }[e.data] || `Erro ${e.data}.`;
        toast(msg, true);
      },
    },
  });
  clockTimer = setInterval(tick, 200);
}

async function fetchTitle(id) {
  try {
    const r = await fetch(`https://www.youtube.com/oembed?format=json&url=${encodeURIComponent(`https://www.youtube.com/watch?v=${id}`)}`);
    if (!r.ok) return;
    const j = await r.json();
    const input = document.getElementById("etitle");
    if (input && !ed.titleTouched && !input.value.trim() && j.title) input.value = j.title.slice(0, 80);
  } catch (e) { /* sem título automático: a pessoa digita */ }
}

function currentMs() {
  if (!yt || !ytReady || typeof yt.getCurrentTime !== "function") return null;
  return Math.round(yt.getCurrentTime() * 1000);
}

function tick() {
  const now = currentMs();
  const c = document.getElementById("eclock");
  if (!c) return stopEditorPlayer();
  c.textContent = now == null ? "--:--" : fmt(now, true);
  if (previewing && now != null) {
    const end = ed.end ?? Math.round(yt.getDuration() * 1000);
    if (now >= end - 50 || now < ed.start - 1500) yt.seekTo(ed.start / 1000, true);
  }
}

function updateMarks() {
  const vs = document.getElementById("vstart");
  if (!vs) return;
  vs.textContent = fmt(ed.start, true);
  document.getElementById("vend").textContent = ed.end == null ? "fim do vídeo" : fmt(ed.end, true);
  const toEnd = document.getElementById("etoend");
  if (toEnd) toEnd.checked = ed.end == null;
}

function mark(which) {
  const now = currentMs();
  if (now == null) return toast("Dê play no vídeo primeiro.", true);
  if (which === "start") {
    ed.start = now;
    if (ed.end != null && ed.end <= ed.start) ed.end = null;
  } else {
    if (now <= ed.start + 500) return toast("O fim precisa ser depois do início.", true);
    ed.end = now;
  }
  updateMarks();
  if (navigator.vibrate) navigator.vibrate(30);
}

function nudge(which, delta) {
  if (which === "start") {
    ed.start = Math.max(0, ed.start + delta);
    if (ed.end != null && ed.end <= ed.start) ed.end = ed.start + 1000;
  } else {
    const base = ed.end ?? (currentMs() || ed.start + 10000);
    ed.end = Math.max(ed.start + 1000, base + delta);
  }
  updateMarks();
  gotoMark(which);
}

function gotoMark(which) {
  if (!yt || !ytReady) return;
  const target = which === "start" ? ed.start : Math.max(ed.start, (ed.end ?? ed.start) - 3000);
  yt.seekTo(target / 1000, true);
  yt.playVideo();
}

function togglePreview() {
  if (!yt || !ytReady) return toast("Carregue o vídeo primeiro.", true);
  previewing = !previewing;
  document.getElementById("epreview").textContent = previewing ? "⏹ Parar o teste" : "🔁 Testar o trecho aqui no celular";
  if (previewing) { yt.seekTo(ed.start / 1000, true); yt.playVideo(); }
}

function collectForm() {
  if (!ed.youtubeId) throw new Error("Cole um link do YouTube.");
  const mode = document.getElementById("emode").value;
  const repeat = Math.max(1, Math.min(999, parseInt(document.getElementById("erepeat").value, 10) || 1));
  if (mode !== "FULL_VIDEO_INFINITE" && ed.end != null) {
    if (ed.end <= ed.start) throw new Error("O fim precisa ser depois do início.");
    if (ed.end - ed.start < 1000) throw new Error("O trecho precisa ter pelo menos 1 segundo.");
  }
  if (yt && ytReady) {
    const dur = Math.round(yt.getDuration() * 1000);
    if (dur > 0 && ed.start >= dur) throw new Error("O início está depois do fim do vídeo.");
  }
  return {
    youtube_id: ed.youtubeId,
    title: document.getElementById("etitle").value.trim().slice(0, 80) || "Sem nome",
    start_ms: mode === "FULL_VIDEO_INFINITE" ? 0 : ed.start,
    end_ms: mode === "FULL_VIDEO_INFINITE" ? null : ed.end,
    mode,
    repeat_count: repeat,
    engine: document.getElementById("eengine").value,
    visible: document.getElementById("evisible").checked,
    favorite: document.getElementById("efav").checked,
  };
}

async function save(andPlay) {
  let row;
  try {
    row = collectForm();
  } catch (e) {
    return toast(e.message, true);
  }
  let savedId = ed.id;
  if (ed.id) {
    const { error } = await sb.from("videos").update(row).eq("id", ed.id);
    if (error) return toast(friendlyError(error), true);
  } else {
    row.position = videos.length;
    const { data, error } = await sb.from("videos").insert(row).select("id").single();
    if (error) return toast(friendlyError(error), true);
    savedId = data.id;
  }
  toast("Salvo! Já aparece para todos.");
  await refreshAll();
  if (andPlay) await sendCommand("PLAY_VIDEO", savedId);
  go("#/");
}

async function remove(v) {
  if (!confirm(`Excluir “${v.title || "este vídeo"}” da lista de todos?`)) return;
  const { error } = await sb.from("videos").delete().eq("id", v.id);
  if (error) return toast(friendlyError(error), true);
  toast("Excluído.");
  await refreshAll();
  go("#/");
}

// ------------------------------------------------------------ sequências


function renderPlaylistEditor(id) {
  const existing = id ? playlists.find((x) => x.id === id) : null;
  if (id && !existing) { toast("Sequência não encontrada.", true); return go("#/"); }
  if (!pe || pe.key !== (id || "nova")) {
    pe = {
      key: id || "nova",
      id: existing ? existing.id : null,
      title: existing ? existing.title : "",
      ids: existing ? [...existing.video_ids].filter((v) => videos.some((x) => x.id === v)) : [],
      visible: existing ? existing.visible : true,
    };
  }
  app.dataset.view = "sequencia";
  const chosen = pe.ids.map((vid, i) => {
    const v = videos.find((x) => x.id === vid);
    return `<div class="member">
      <b style="width:22px">${i + 1}</b>
      <img class="thumb" style="width:72px" src="${thumb(v.youtube_id)}" alt="">
      <div class="grow small">${esc(v.title || "vídeo")}<div class="muted">${esc(segmentLabel(v))}${v.visible ? "" : " · escondido (não toca)"}</div></div>
      <button class="icon" data-up="${i}" aria-label="Subir" ${i === 0 ? "disabled" : ""}>↑</button>
      <button class="icon" data-down="${i}" aria-label="Descer" ${i === pe.ids.length - 1 ? "disabled" : ""}>↓</button>
      <button class="icon" data-del="${i}" aria-label="Tirar">✕</button>
    </div>`;
  }).join("");
  const options = videos.map((v) => `<div class="member">
      <img class="thumb" style="width:72px" src="${thumb(v.youtube_id)}" alt="">
      <div class="grow small">${esc(v.title || "vídeo")}<div class="muted">${esc(segmentLabel(v))}</div></div>
      <button data-add="${v.id}">＋ Pôr</button>
    </div>`).join("");

  app.innerHTML = `
    <div class="topbar">
      <button class="ghost" onclick="location.hash='#/'">‹ Voltar</button>
      <div class="title"><h1 style="font-size:20px">${existing ? "Editar sequência" : "Nova sequência"}</h1></div>
    </div>
    <div class="card">
      <label for="ptitle">Nome</label>
      <input id="ptitle" maxlength="60" placeholder="ex.: Trem e bombeiro" value="${esc(pe.title)}">
      <label class="check"><input type="checkbox" id="pvisible" ${pe.visible ? "checked" : ""}> Aparece para ele na TV</label>
    </div>
    <div class="card">
      <h2 style="margin-top:0">Ordem (${pe.ids.length})</h2>
      ${chosen || `<p class="small muted">Toque em “＋ Pôr” nos vídeos abaixo, na ordem em que devem tocar. Depois do último, volta para o primeiro.</p>`}
    </div>
    <div class="card">
      <h2 style="margin-top:0">Vídeos salvos</h2>
      ${options || `<p class="small muted">Cadastre vídeos primeiro.</p>`}
    </div>
    <div class="stack">
      <button class="primary big" id="psaveplay">💾 Salvar e tocar na TV</button>
      <button class="big" id="psave">Salvar</button>
      ${existing ? `<button class="danger big" id="pdelete">Excluir esta sequência</button>` : ""}
    </div>`;

  const keepTitle = () => { pe.title = document.getElementById("ptitle").value; pe.visible = document.getElementById("pvisible").checked; };
  const redraw = () => { keepTitle(); const y = window.scrollY; renderPlaylistEditor(id); window.scrollTo(0, y); };
  app.querySelectorAll("[data-add]").forEach((b) => { b.onclick = () => { pe.ids.push(b.dataset.add); redraw(); toast("Colocado na sequência."); }; });
  app.querySelectorAll("[data-del]").forEach((b) => { b.onclick = () => { pe.ids.splice(+b.dataset.del, 1); redraw(); }; });
  app.querySelectorAll("[data-up]").forEach((b) => { b.onclick = () => { const i = +b.dataset.up; [pe.ids[i - 1], pe.ids[i]] = [pe.ids[i], pe.ids[i - 1]]; redraw(); }; });
  app.querySelectorAll("[data-down]").forEach((b) => { b.onclick = () => { const i = +b.dataset.down; [pe.ids[i + 1], pe.ids[i]] = [pe.ids[i], pe.ids[i + 1]]; redraw(); }; });
  document.getElementById("psave").onclick = () => { keepTitle(); savePlaylist(false); };
  document.getElementById("psaveplay").onclick = () => { keepTitle(); savePlaylist(true); };
  if (existing) document.getElementById("pdelete").onclick = async () => {
    if (!confirm(`Excluir a sequência “${existing.title || "sem nome"}”? Os vídeos continuam salvos.`)) return;
    const { error } = await sb.from("playlists").delete().eq("id", existing.id);
    if (error) return toast(friendlyError(error), true);
    pe = null;
    toast("Sequência excluída.");
    await refreshAll();
    go("#/");
  };
}

async function savePlaylist(andPlay) {
  if (!pe.ids.length) return toast("Coloque pelo menos um vídeo.", true);
  const row = { title: pe.title.trim().slice(0, 60) || "Sequência", video_ids: pe.ids, visible: pe.visible };
  let id = pe.id;
  if (id) {
    const { error } = await sb.from("playlists").update(row).eq("id", id);
    if (error) return toast(friendlyError(error), true);
  } else {
    row.position = playlists.length;
    const { data, error } = await sb.from("playlists").insert(row).select("id").single();
    if (error) return toast(friendlyError(error), true);
    id = data.id;
  }
  pe = null;
  toast("Sequência salva!");
  await refreshAll();
  if (andPlay) await sendCommand("PLAY_PLAYLIST", null, null, id);
  go("#/");
}

// ------------------------------------------------------------ conectar TV

function renderPairTv() {
  app.innerHTML = `
    <div class="topbar"><button class="ghost" onclick="location.hash='#/'">‹ Voltar</button>
      <div class="title"><h1 style="font-size:20px">Conectar a TV</h1></div></div>
    <div class="card stack">
      <ol class="steps">
        <li>Na TV, abra o <b>Meu Loop TV</b>.</li>
        <li>Ela mostra um código de <b>6 números</b>.</li>
        <li>Digite o código aqui.</li>
      </ol>
      <label for="tcode">Código da TV</label>
      <input id="tcode" inputmode="numeric" maxlength="7" placeholder="123456" autocomplete="one-time-code">
      <label for="tname">Nome da TV</label>
      <input id="tname" value="TV da sala">
      <button class="primary big" id="tbtn">Conectar</button>
    </div>`;
  document.getElementById("tbtn").onclick = async () => {
    const code = document.getElementById("tcode").value.replace(/\D/g, "");
    if (code.length !== 6) return toast("O código tem 6 números.", true);
    const { error } = await sb.rpc("pair_tv", { p_code: code, p_name: document.getElementById("tname").value });
    if (error) return toast(friendlyError(error), true);
    toast("TV conectada! Em alguns segundos ela mostra a lista.");
    await refreshAll();
    go("#/");
  };
}

// ------------------------------------------------------------ família

function inviteLink() {
  return `${location.origin}${location.pathname}#c=${family.join_code}`;
}

function renderFamily() {
  app.dataset.view = "familia";
  familySig = JSON.stringify(members);
  const isIos = /iPhone|iPad|iPod/i.test(navigator.userAgent);
  const standalone = window.matchMedia("(display-mode: standalone)").matches || navigator.standalone;
  app.innerHTML = `
    <div class="topbar"><button class="ghost" onclick="location.hash='#/'">‹ Voltar</button>
      <div class="title"><h1 style="font-size:20px">${esc(family.name)}</h1></div></div>

    <div class="card stack">
      <h2 style="margin-top:0">Convidar alguém</h2>
      <p class="small muted">Mande o link para a pessoa (WhatsApp, por exemplo). Ao abrir, ela só digita o nome.</p>
      <div class="code">${esc(family.join_code)}</div>
      <button class="primary big" id="fshare">📤 Enviar convite</button>
      ${family.is_admin ? `<button class="ghost" id="frotate">Trocar o código (o antigo deixa de valer)</button>` : ""}
    </div>

    <div class="card">
      <h2 style="margin-top:0">Quem está na família</h2>
      ${members.map((m) => `<div class="member">
          <span>${m.kind === "tv" ? "📺" : "📱"}</span>
          <div class="grow"><b>${esc(m.display_name || "Sem nome")}</b>${m.is_admin ? '<span class="badge">admin</span>' : ""}${m.user_id === me.id ? '<span class="badge">você</span>' : ""}</div>
          ${family.is_admin && m.user_id !== me.id ? `<button class="danger" data-remove="${m.user_id}" data-name="${esc(m.display_name)}">Remover</button>` : ""}
        </div>`).join("")}
      <button style="margin-top:10px" onclick="location.hash='#/tv'">📺 Conectar outra TV</button>
    </div>

    <div class="card">
      <h2 style="margin-top:0">Instalar como app</h2>
      ${standalone ? `<p class="small">✅ Já está instalado neste celular.</p>` : isIos
        ? `<ol class="steps small"><li>No <b>Safari</b>, toque em <b>Compartilhar</b> (quadrado com seta).</li><li>Escolha <b>Adicionar à Tela de Início</b>.</li></ol>`
        : `<ol class="steps small"><li>No <b>Chrome</b>, toque no menu <b>⋮</b>.</li><li>Escolha <b>Instalar app</b> (ou “Adicionar à tela inicial”).</li><li>Depois, no YouTube: <b>Compartilhar → Meu Loop</b> já abre o editor.</li></ol>`}
      ${isIos ? `<details><summary class="small muted">Atalho no “Compartilhar” do YouTube (iPhone)</summary>
        <ol class="steps small">
          <li>Abra o app <b>Atalhos</b> → <b>+</b> → dê o nome <b>Meu Loop TV</b>.</li>
          <li>Toque no <b>ⓘ</b> e ligue <b>Mostrar na Folha de Compartilhamento</b>; em tipos, deixe só <b>URLs</b>.</li>
          <li>Adicione a ação <b>Abrir URLs</b> com o texto:<br><code style="word-break:break-all">${esc(location.origin + location.pathname)}?url=</code> seguido da variável <b>Entrada do Atalho</b>.</li>
          <li>No YouTube: <b>Compartilhar → Mais → Meu Loop TV</b>.</li>
        </ol></details>` : ""}
    </div>

    <div class="card stack">
      <label for="myname">Seu nome</label>
      <div class="row"><input id="myname" class="grow" value="${esc(family.my_name || "")}"><button id="fsavename">Salvar</button></div>
      <button class="ghost" id="fleave">Sair da família neste celular</button>
    </div>`;

  document.getElementById("fshare").onclick = async () => {
    const text = `Entre na lista de vídeos do ${family.name} no Meu Loop TV: ${inviteLink()}`;
    if (navigator.share) {
      try { await navigator.share({ title: "Meu Loop TV", text }); } catch (e) { /* cancelado */ }
    } else {
      await navigator.clipboard.writeText(text);
      toast("Convite copiado. Cole no WhatsApp.");
    }
  };
  const rot = document.getElementById("frotate");
  if (rot) rot.onclick = async () => {
    if (!confirm("Trocar o código? Quem já está na família continua; só o convite antigo para de funcionar.")) return;
    const { error } = await sb.rpc("rotate_join_code");
    if (error) return toast(friendlyError(error), true);
    await loadFamily();
    renderFamily();
    toast("Código trocado.");
  };
  app.querySelectorAll("[data-remove]").forEach((b) => {
    b.onclick = async () => {
      if (!confirm(`Remover ${b.dataset.name || "esta pessoa"} da família?`)) return;
      const { error } = await sb.from("members").delete().eq("user_id", b.dataset.remove);
      if (error) return toast(friendlyError(error), true);
      toast("Removido.");
      refreshAll();
    };
  });
  document.getElementById("fsavename").onclick = async () => {
    const name = document.getElementById("myname").value.trim();
    if (!name) return;
    const { error } = await sb.from("members").update({ display_name: name }).eq("user_id", me.id);
    if (error) return toast(friendlyError(error), true);
    family.my_name = name;
    toast("Nome salvo.");
    refreshAll();
  };
  document.getElementById("fleave").onclick = async () => {
    if (!confirm("Sair da família neste celular? Para voltar, vai precisar do código de convite.")) return;
    await sb.from("members").delete().eq("user_id", me.id);
    await sb.auth.signOut();
    location.href = location.pathname;
  };
}

boot();
