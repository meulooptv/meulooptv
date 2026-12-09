/*
 * Meu Loop TV — versão para TV (LG webOS e navegadores de TV).
 * Escrito em JavaScript ES5 (sem arrow functions, let/const ou template strings) para
 * funcionar nos navegadores antigos das TVs. Faz o mesmo que o app Android da TV:
 * pareamento por código, lista da família, comandos do celular e loop dos trechos.
 *
 * Teste sem nuvem: tv/?demo=VIDEOID,inicio_s,fim_s;VIDEOID,inicio_s,fim_s
 */
(function () {
  "use strict";

  var CFG = window.MEULOOP_CONFIG || {};
  var BASE = CFG.supabaseUrl;
  var KEY = CFG.supabaseKey;

  var POLL_MS = 3000;
  var LIBRARY_MS = 20000;
  var STATUS_MS = 15000;
  var PAIRING_RENEW_MS = 13 * 60000;

  // Teclas do controle (LG webOS: Voltar = 461).
  var K = { LEFT: 37, UP: 38, RIGHT: 39, DOWN: 40, OK: 13, BACK: 461, ESC: 27, BKSP: 8, PLAY: 415, PAUSE: 19, PLAYPAUSE: 10252, STOP: 413 };

  function $(id) { return document.getElementById(id); }
  function now() { return Date.now(); }
  function find(list, fn) { for (var i = 0; i < list.length; i++) if (fn(list[i])) return list[i]; return null; }
  function esc(s) {
    return String(s == null ? "" : s).replace(/[&<>"']/g, function (c) {
      return { "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[c];
    });
  }
  function fmt(ms) {
    if (ms == null) return "fim";
    var s = Math.floor(ms / 1000), h = Math.floor(s / 3600), m = Math.floor((s % 3600) / 60), r = s % 60;
    var mm = (h > 0 && m < 10 ? "0" : "") + m, ss = (r < 10 ? "0" : "") + r;
    return (h > 0 ? h + ":" : "") + mm + ":" + ss;
  }
  function log(msg) { try { console.log("[MeuLoopTV] " + msg); } catch (e) {} }
  function store(k, v) { try { if (v == null) localStorage.removeItem(k); else localStorage.setItem(k, v); } catch (e) {} }
  function load(k) { try { return localStorage.getItem(k); } catch (e) { return null; } }

  // =========================================================== nuvem (REST do Supabase)

  function HttpError(code, body) { this.code = code; this.body = body || ""; }
  HttpError.prototype.friendly = function () {
    try {
      var o = JSON.parse(this.body);
      return o.message || o.msg || o.error_description || ("Erro " + this.code + " do servidor.");
    } catch (e) { return "Erro " + this.code + " do servidor."; }
  };

  function raw(method, path, body, bearer) {
    return new Promise(function (resolve, reject) {
      var x = new XMLHttpRequest();
      x.open(method, BASE + path, true);
      x.timeout = 15000;
      x.setRequestHeader("apikey", KEY);
      x.setRequestHeader("Accept", "application/json");
      if (bearer) x.setRequestHeader("Authorization", "Bearer " + bearer);
      if (body != null) x.setRequestHeader("Content-Type", "application/json; charset=utf-8");
      x.onload = function () {
        if (x.status >= 200 && x.status < 300) resolve(x.responseText);
        else reject(new HttpError(x.status, x.responseText));
      };
      x.onerror = function () { reject(new HttpError(0, "")); };
      x.ontimeout = function () { reject(new HttpError(0, "")); };
      x.send(body != null ? JSON.stringify(body) : null);
    });
  }

  var session = {
    access: load("mlt_access"),
    refresh: load("mlt_refresh"),
    exp: +(load("mlt_exp") || 0),
  };
  var sessionPromise = null;

  function saveSession(json) {
    var o = JSON.parse(json);
    session.access = o.access_token;
    session.refresh = o.refresh_token;
    session.exp = o.expires_at || Math.floor(now() / 1000) + (o.expires_in || 3600);
    store("mlt_access", session.access);
    store("mlt_refresh", session.refresh);
    store("mlt_exp", String(session.exp));
  }

  function forgetSession() {
    session = { access: null, refresh: null, exp: 0 };
    store("mlt_access", null); store("mlt_refresh", null); store("mlt_exp", null);
  }

  /** Token válido: renova, ou cria um usuário anônimo na primeira vez. */
  function ensureSession() {
    if (session.access && Math.floor(now() / 1000) < session.exp - 60) return Promise.resolve();
    if (sessionPromise) return sessionPromise;
    var p;
    if (session.refresh) {
      p = raw("POST", "/auth/v1/token?grant_type=refresh_token", { refresh_token: session.refresh }, null)
        .then(saveSession, function (e) {
          if (e.code !== 400 && e.code !== 401 && e.code !== 403) throw e;
          log("Sessão expirou; criando outra (será preciso parear de novo).");
          return raw("POST", "/auth/v1/signup", { data: {} }, null).then(saveSession);
        });
    } else {
      p = raw("POST", "/auth/v1/signup", { data: {} }, null).then(saveSession);
    }
    sessionPromise = p.then(function () { sessionPromise = null; }, function (e) { sessionPromise = null; throw e; });
    return sessionPromise;
  }

  function authed(method, path, body) {
    return ensureSession().then(function () {
      return raw(method, path, body, session.access);
    }).then(null, function (e) {
      if (!(e instanceof HttpError) || e.code !== 401) throw e;
      session.exp = 0;
      return ensureSession().then(function () { return raw(method, path, body, session.access); });
    });
  }
  function rpc(name, args) { return authed("POST", "/rest/v1/rpc/" + name, args || {}); }
  function get(q) { return authed("GET", "/rest/v1/" + q, null).then(function (t) { return JSON.parse(t); }); }

  // =========================================================== dados

  var ui = { phase: "CONNECTING", code: null, family: null, tvName: null, message: null };
  var videos = [];
  var playlists = [];
  var pairingAt = 0;
  var lastLibraryAt = 0;
  var forceLibrary = true;
  var lastStatusAt = 0;
  var lastStatusKey = "";

  function sortVideos(list) {
    return list.slice().sort(function (a, b) {
      if (!!b.favorite !== !!a.favorite) return b.favorite ? 1 : -1;
      if ((a.position || 0) !== (b.position || 0)) return (a.position || 0) - (b.position || 0);
      return String(a.created_at) < String(b.created_at) ? -1 : 1;
    });
  }

  function segmentOf(v) {
    if (v.mode === "FULL_VIDEO_INFINITE") return { v: v.youtube_id, s: 0, e: null, t: v.title, c: v.id };
    return { v: v.youtube_id, s: v.start_ms || 0, e: v.end_ms == null ? null : v.end_ms, t: v.title, c: v.id };
  }

  function playableVideos(pl) {
    var out = [];
    for (var i = 0; i < (pl.video_ids || []).length; i++) {
      var id = pl.video_ids[i];
      var v = find(videos, function (x) { return x.id === id; });
      if (v && v.visible) out.push(v);
    }
    return out;
  }

  function loadCache() {
    try {
      videos = JSON.parse(load("mlt_videos") || "[]");
      playlists = JSON.parse(load("mlt_playlists") || "[]");
    } catch (e) { videos = []; playlists = []; }
  }

  // =========================================================== ciclo com a nuvem

  var wakeTimer = null;
  function schedule(ms) {
    if (wakeTimer) clearTimeout(wakeTimer);
    wakeTimer = setTimeout(cycleSafe, ms);
  }
  function wake() { schedule(50); }

  var backoff = POLL_MS;
  var cycling = false;
  function cycleSafe() {
    if (cycling) return schedule(500);
    cycling = true;
    cycle().then(function () {
      cycling = false;
      backoff = POLL_MS;
      schedule(POLL_MS);
    }, function (e) {
      cycling = false;
      var body = (e && e.body) || "";
      if (body.indexOf("SESSAO_INVALIDA") >= 0 || body.indexOf("23503") >= 0) {
        log("Sessão desta TV não existe mais na nuvem; criando outra.");
        forgetSession();
      }
      ui.message = e instanceof HttpError && e.code ? e.friendly() : "Sem conexão com a nuvem.";
      if (ui.phase !== "PAIRED") ui.phase = "OFFLINE";
      renderHome();
      backoff = Math.min(backoff * 2, 60000);
      schedule(backoff);
    });
  }

  function cycle() {
    return rpc("tv_poll").then(function (t) {
      var poll = JSON.parse(t);
      if (!poll.paired) return unpaired();
      var was = ui.phase === "PAIRED" && !ui.message;
      ui = { phase: "PAIRED", code: null, family: poll.family_name, tvName: poll.tv_name, message: null };
      var cmds = poll.commands || [];
      var needs = !was || forceLibrary || now() - lastLibraryAt > LIBRARY_MS;
      for (var i = 0; i < cmds.length; i++) {
        if (cmds[i].command === "PLAY_VIDEO" || cmds[i].command === "PLAY_PLAYLIST" || cmds[i].command === "RELOAD_LIBRARY") needs = true;
      }
      return (needs ? refreshLibrary() : Promise.resolve()).then(function () {
        for (var j = 0; j < cmds.length; j++) execute(cmds[j]);
        renderHome();
        return reportStatus(cmds.length > 0);
      });
    });
  }

  function unpaired() {
    if (videos.length || playlists.length) {
      videos = []; playlists = [];
      store("mlt_videos", "[]"); store("mlt_playlists", "[]");
    }
    if (ui.phase !== "NEEDS_PAIRING") { ui = { phase: "NEEDS_PAIRING", code: null }; pairingAt = 0; }
    if (!ui.code || now() - pairingAt > PAIRING_RENEW_MS) {
      return rpc("tv_request_pairing").then(function (t) {
        var code = JSON.parse(t);
        pairingAt = now();
        ui = { phase: "NEEDS_PAIRING", code: String(code) };
        renderHome();
      });
    }
    renderHome();
    return Promise.resolve();
  }

  function refreshLibrary() {
    return get("videos?select=*&order=favorite.desc,position.asc,created_at.asc").then(function (list) {
      videos = sortVideos(list);
      store("mlt_videos", JSON.stringify(videos));
      lastLibraryAt = now();
      forceLibrary = false;
      return get("playlists?select=*&order=position.asc,created_at.asc").then(function (pl) {
        playlists = pl;
        store("mlt_playlists", JSON.stringify(playlists));
      }, function (e) { log("Sequências indisponíveis: " + (e.friendly ? e.friendly() : e)); });
    });
  }

  function execute(c) {
    log("Comando do celular: " + c.command + " " + (c.video_id || c.playlist_id || ""));
    switch (c.command) {
      case "PLAY_VIDEO":
        var v = find(videos, function (x) { return x.id === c.video_id; });
        if (v) playVideo(v); else log("Vídeo não está na lista");
        break;
      case "PLAY_PLAYLIST":
        var pl = find(playlists, function (x) { return x.id === c.playlist_id; });
        if (pl) playPlaylist(pl); else log("Sequência não encontrada");
        break;
      case "PAUSE": loop.pause(); break;
      case "RESUME": loop.resume(); break;
      case "RESTART": loop.restart(); break;
      case "STOP": stopPlayback(); break;
    }
  }

  function reportStatus(force) {
    if (ui.phase !== "PAIRED" || DEMO) return Promise.resolve();
    var st = loop.state();
    var key = st.status + "|" + st.cloudId + "|" + st.loops;
    var t = now();
    var changed = key !== lastStatusKey;
    if (!force && t - lastStatusAt < STATUS_MS && !(changed && t - lastStatusAt >= 2000)) return Promise.resolve();
    lastStatusKey = key;
    lastStatusAt = t;
    return rpc("tv_report_status", {
      p_state: st.status,
      p_message: st.message,
      p_video_id: st.cloudId,
      p_position_ms: st.active ? Math.round(st.position * 1000) : null,
      p_completed_loops: st.active ? st.loops : null,
      p_engine: st.active ? "EMBEDDED" : null,
    }).then(null, function (e) { log("Falha ao enviar status: " + (e.friendly ? e.friendly() : e)); });
  }

  // =========================================================== tela inicial

  var items = [];
  var focusIndex = 0;
  var gridSig = "";
  var COLS = 3;

  function homeItems() {
    var out = [];
    for (var i = 0; i < playlists.length; i++) {
      var pl = playlists[i];
      if (!pl.visible) continue;
      var vs = playableVideos(pl);
      if (vs.length) out.push({ kind: "seq", id: "s:" + pl.id, pl: pl, videos: vs });
    }
    for (var j = 0; j < videos.length; j++) {
      if (videos[j].visible) out.push({ kind: "video", id: "v:" + videos[j].id, v: videos[j] });
    }
    if (out.length) out.push({ kind: "login", id: "login" });
    return out;
  }

  function cardHtml(it, i) {
    var yt, title, sub, badge = "";
    if (it.kind === "login") {
      return '<div class="card login' + (i === focusIndex ? " focus" : "") + '" data-i="' + i + '">' +
        '<div class="thumb login-thumb"><div class="login-icon">▶</div></div>' +
        '<div class="card-title">Entrar no YouTube</div>' +
        '<div class="card-sub">Use sua conta Premium (sem anúncios)</div></div>';
    }
    if (it.kind === "seq") {
      yt = it.videos[0].youtube_id;
      title = it.pl.title || "Sequência";
      sub = it.videos.length + " vídeo" + (it.videos.length === 1 ? "" : "s") + " em sequência";
      badge = '<div class="badge">🔁 Sequência</div>';
    } else {
      var v = it.v;
      yt = v.youtube_id;
      title = (v.favorite ? "★ " : "") + (v.title || "Vídeo");
      sub = v.mode === "FULL_VIDEO_INFINITE" ? "Vídeo inteiro"
        : v.end_ms == null ? fmt(v.start_ms) + " até o fim" : fmt(v.start_ms) + " – " + fmt(v.end_ms);
    }
    return '<div class="card' + (i === focusIndex ? " focus" : "") + '" data-i="' + i + '">' +
      '<div class="thumb"><img src="https://i.ytimg.com/vi/' + esc(yt) + '/hqdefault.jpg" alt="">' + badge + "</div>" +
      '<div class="card-title">' + esc(title) + "</div>" +
      '<div class="card-sub">' + esc(sub) + "</div></div>";
  }

  function renderHome() {
    var status = $("status");
    if (ui.phase === "PAIRED") status.textContent = [ui.family, ui.tvName].filter(Boolean).join(" · ") + (ui.message ? "  ·  " + ui.message : "");
    else if (ui.phase === "OFFLINE") status.textContent = "Sem conexão com a nuvem — mostrando a última lista.";
    else if (ui.phase === "NEEDS_PAIRING") status.textContent = "Esta TV ainda não está na família.";
    else status.textContent = DEMO ? "Modo de teste" : "Conectando…";

    var showPair = ui.phase === "NEEDS_PAIRING" && ui.code;
    $("pair").className = showPair ? "pair" : "pair hidden";
    if (showPair) {
      var c = ui.code;
      $("pairCode").textContent = c.length === 6 ? c.slice(0, 3) + " " + c.slice(3) : c;
      $("grid").className = "grid hidden";
      $("empty").className = "empty hidden";
      gridSig = "";
      return;
    }

    var newItems = homeItems();
    if (!newItems.length) {
      $("grid").className = "grid hidden";
      $("empty").className = "empty";
      $("empty").innerHTML = ui.phase === "PAIRED"
        ? "A lista está vazia.<br>Adicione vídeos pelo celular, no app Meu Loop TV."
        : ui.phase === "NEEDS_PAIRING" ? "Gerando o código para conectar esta TV…" : "Conectando à lista da família…";
      gridSig = "";
      items = [];
      return;
    }
    $("empty").className = "empty hidden";
    $("grid").className = "grid";

    // Só redesenha se a lista mudou (evita piscar e não perde o cartão selecionado).
    var sig = JSON.stringify(newItems.map(function (it) {
      if (it.kind === "seq") return [it.id, it.pl.title, it.videos.map(function (v) { return v.id; })];
      if (it.kind === "video") return [it.id, it.v.title, it.v.favorite, it.v.mode, it.v.start_ms, it.v.end_ms, it.v.youtube_id];
      return [it.id];
    }));
    if (sig === gridSig) return;
    var focusedId = items[focusIndex] && items[focusIndex].id;
    items = newItems;
    gridSig = sig;
    var idx = 0;
    for (var i = 0; i < items.length; i++) if (items[i].id === focusedId) idx = i;
    focusIndex = idx;
    var html = '<div class="grid-inner" id="gridInner">';
    for (var j = 0; j < items.length; j++) html += cardHtml(items[j], j);
    $("grid").innerHTML = html + "</div>";
    var cards = $("grid").getElementsByClassName("card");
    for (var k = 0; k < cards.length; k++) {
      cards[k].onclick = (function (n) { return function () { setFocus(n); pick(n); }; })(k);
      cards[k].onmouseover = (function (n) { return function () { setFocus(n); }; })(k);
    }
    scrollToFocus();
  }

  function setFocus(i) {
    if (!items.length) return;
    focusIndex = Math.max(0, Math.min(items.length - 1, i));
    var cards = $("grid").getElementsByClassName("card");
    for (var k = 0; k < cards.length; k++) {
      var base = items[k] && items[k].kind === "login" ? "card login" : "card";
      cards[k].className = k === focusIndex ? base + " focus" : base;
    }
    scrollToFocus();
  }

  function scrollToFocus() {
    var inner = $("gridInner");
    if (!inner) return;
    var row = Math.floor(focusIndex / COLS);
    var first = inner.firstChild;
    var rowH = first ? first.offsetHeight + 36 : 488;
    var shift = row * rowH;
    inner.style.webkitTransform = "translateY(-" + shift + "px)";
    inner.style.transform = "translateY(-" + shift + "px)";
  }

  function pick(i) {
    var it = items[i];
    if (!it) return;
    if (it.kind === "login") askLogin();
    else if (it.kind === "seq") playPlaylist(it.pl);
    else playVideo(it.v);
  }

  // =========================================================== player e loop

  var yt = null;          // YT.Player
  var ytReady = false;
  var apiReady = false;
  var lastError = null;

  window.onYouTubeIframeAPIReady = function () { apiReady = true; if (pendingStart) startPlan(pendingStart); };
  var pendingStart = null;

  function playVideo(v) {
    var seg = segmentOf(v);
    var mode = v.mode === "REPEAT_COUNT" || v.mode === "PLAY_ONCE" ? v.mode : "INFINITE";
    startPlan({ segments: [seg], mode: mode, repeat: Math.max(1, v.repeat_count || 1), title: v.title });
  }

  function playPlaylist(pl) {
    var vs = playableVideos(pl);
    if (!vs.length) return log("Sequência sem vídeos visíveis");
    startPlan({ segments: vs.map(segmentOf), mode: "INFINITE", repeat: 1, title: pl.title || "Sequência" });
  }

  function showPlayer(on) {
    if (on && !playerVisible()) {
      try { history.pushState({ player: 1 }, "", location.href); } catch (e) {}
    }
    $("playerScreen").className = on ? "screen" : "screen hidden";
    $("home").className = on ? "screen hidden" : "screen";
  }

  function startPlan(plan) {
    showPlayer(true);
    if (!apiReady) { pendingStart = plan; loop.setLoading("Carregando o player do YouTube…"); return; }
    pendingStart = null;
    loop.start(plan);
    var first = plan.segments[0];
    if (yt && ytReady) {
      lastError = null;
      yt.loadVideoById({ videoId: first.v, startSeconds: first.s / 1000 });
    } else if (!yt) {
      createPlayer(first);
    }
    showBar(6000);
    wake();
  }

  function createPlayer(first) {
    ytReady = false;
    yt = new YT.Player("player", {
      width: "100%", height: "100%", videoId: first.v,
      playerVars: {
        autoplay: 1, controls: 0, rel: 0, playsinline: 1, iv_load_policy: 3, enablejsapi: 1,
        disablekb: 1, fs: 0, modestbranding: 1,
        start: Math.floor(first.s / 1000), origin: location.protocol + "//" + location.host,
      },
      events: {
        onReady: function (e) {
          ytReady = true;
          try { e.target.getIframe().setAttribute("tabindex", "-1"); } catch (x) {}
          if (/[?&]mute=1/.test(location.search)) { try { e.target.mute(); } catch (x) {} }
          // Pediram outro vídeo enquanto o player abria: carrega o atual do plano.
          var st = loop.state();
          if (st.seg && st.seg.v !== first.v) {
            try { e.target.loadVideoById({ videoId: st.seg.v, startSeconds: st.seg.s / 1000 }); } catch (x) {}
          } else {
            try { e.target.playVideo(); } catch (x) {}
          }
        },
        onStateChange: function (e) { if (e.data === 1) lastError = null; },
        onError: function (e) { lastError = e.data; log("Erro do player: " + e.data); },
      },
    });
  }

  function stopPlayback() {
    // Parou por comando do celular ou pela tecla: tira o passo do player do histórico,
    // para o próximo Voltar não ser "perdido".
    var inHistory = false;
    try { inHistory = !!(history.state && history.state.player); } catch (e) {}
    if (inHistory) { try { history.back(); } catch (e) {} }
    loop.stop();
    try { if (yt && ytReady) yt.stopVideo(); } catch (e) {}
    showPlayer(false);
    hideBar();
    wake();
  }

  function snapshot() {
    if (!yt || !ytReady) return null;
    try {
      var url = yt.getVideoUrl() || "";
      var m = /[?&]v=([A-Za-z0-9_-]{11})/.exec(url);
      return { t: yt.getCurrentTime() || 0, d: yt.getDuration() || 0, s: yt.getPlayerState(), id: m ? m[1] : null, err: lastError };
    } catch (e) { return null; }
  }

  /*
   * Motor de loop (versão simplificada do LoopStateMachine do Android, para o player
   * incorporado, que informa o ID do vídeo). Vigia a posição a cada 250 ms (100 ms perto
   * do fim), volta ao início do trecho, troca de vídeo na sequência e se recupera de erros.
   */
  var loop = (function () {
    var plan = null, index = 0, loops = 0, status = "IDLE", message = "Parada";
    var userPaused = false, finished = false, failed = false;
    var pendingSeek = null, pendingLoad = null, lastPlayAt = 0, pauseCmdAt = 0;
    var recoveries = 0, nextRecoveryAt = 0, playingSince = 0, timer = null, loadingSince = 0;

    function seg() { return plan ? plan.segments[index] : null; }
    function set(st, msg) {
      if (st !== status || msg !== message) { status = st; message = msg; updateBar(); }
    }
    function endOf(s, d) {
      var dEnd = d > 0 ? d - 0.3 : null;
      var e = s.e == null ? null : s.e / 1000;
      if (e == null) return dEnd;
      return dEnd == null ? e : Math.min(e, dEnd);
    }
    function seek(sec, play) {
      pendingSeek = { target: sec, at: now(), tries: (pendingSeek && pendingSeek.target === sec ? pendingSeek.tries + 1 : 1) };
      try { yt.seekTo(sec, true); if (play) yt.playVideo(); } catch (e) {}
      set("SEEKING", "Voltando ao início do trecho…");
    }
    function loadSeg(s) {
      pendingSeek = null;
      pendingLoad = { id: s.v, at: now(), tries: pendingLoad && pendingLoad.id === s.v ? pendingLoad.tries + 1 : 1 };
      lastError = null;
      try { yt.loadVideoById({ videoId: s.v, startSeconds: s.s / 1000 }); } catch (e) {}
      set("LOADING", "Carregando vídeo…");
      updateBar();
    }
    function onSegmentEnd(ended) {
      loops++;
      if (plan.segments.length > 1) {
        var cur = seg();
        index = (index + 1) % plan.segments.length;
        var next = seg();
        if (next.v === cur.v) seek(next.s / 1000, ended); else loadSeg(next);
        return;
      }
      if ((plan.mode === "REPEAT_COUNT" && loops >= plan.repeat) || plan.mode === "PLAY_ONCE") {
        finished = true;
        try { yt.pauseVideo(); } catch (e) {}
        set("FINISHED", "Terminou. Aperte OK para repetir.");
        showBar(0);
        return;
      }
      seek(seg().s / 1000, ended);
    }
    function nextDelay(snap, s) {
      if (!snap || !s) return 250;
      var end = endOf(s, snap.d);
      if (snap.s === 1 && end != null && end - snap.t < 0.75) return Math.max(10, Math.min(100, (end - snap.t) * 1000 - 40));
      return 250;
    }

    function tick() {
      timer = null;
      if (!plan) return;
      var snap = snapshot();
      var s = seg();
      step(snap, s);
      timer = setTimeout(tick, nextDelay(snap, seg()));
    }

    function step(snap, s) {
      var t = now();
      if (!snap) {
        if (loadingSince && t - loadingSince > 25000 && yt) {
          log("Player não respondeu; recriando.");
          loadingSince = t;
          try { yt.destroy(); } catch (e) {}
          yt = null; ytReady = false;
          var old = $("player");
          if (old && old.parentNode) old.parentNode.removeChild(old);
          var holder = document.createElement("div");
          holder.id = "player";
          $("playerScreen").insertBefore(holder, $("shield"));
          createPlayer(s);
        }
        return set("WAITING_PLAYER", "Abrindo o vídeo…");
      }
      if (failed || finished) return;

      if (snap.err != null) {
        var e = snap.err;
        if (pendingLoad && t - pendingLoad.at < 1500) return;
        var permanent = e === 2 || e === 5 || e === 100 || e === 101 || e === 150 || e === 153;
        if (permanent) {
          var why = e === 101 || e === 150 ? "o dono do vídeo não deixa tocar fora do YouTube"
            : e === 100 ? "o vídeo foi removido ou é privado" : "o YouTube recusou o vídeo (erro " + e + ")";
          if (plan.segments.length > 1) {
            log("Pulando vídeo da sequência: " + why);
            index = (index + 1) % plan.segments.length;
            return loadSeg(seg());
          }
          failed = true;
          set("FAILED", "Não dá para tocar aqui: " + why + ".");
          showBar(0);
          return;
        }
        if (recoveries >= 5) { failed = true; set("FAILED", "O vídeo falhou várias vezes (erro " + e + ")."); showBar(0); return; }
        if (t >= nextRecoveryAt) {
          recoveries++;
          nextRecoveryAt = t + Math.min(30000, 2000 * Math.pow(2, recoveries - 1));
          loadSeg(s);
          set("RECOVERING", "Erro no player. Tentativa " + recoveries + " de 5…");
        }
        return;
      }

      if (pendingLoad) {
        if (snap.id === pendingLoad.id && snap.s === 1) { pendingLoad = null; loadingSince = 0; }
        else if (t - pendingLoad.at > 20000) {
          if (pendingLoad.tries < 3) loadSeg(s);
          else { pendingLoad = null; failed = true; set("FAILED", "Não foi possível carregar o vídeo. Verifique a internet."); showBar(0); }
          return;
        } else {
          if ((snap.s === -1 || snap.s === 5 || snap.s === 2) && t - lastPlayAt > 3000 && !userPaused) {
            lastPlayAt = t; try { yt.playVideo(); } catch (x) {}
          }
          return set("LOADING", "Carregando vídeo…");
        }
      }

      if (userPaused) {
        if (snap.s === 1 && t - pauseCmdAt > 1500) userPaused = false; // retomou pelo player
        else return set("PAUSED_BY_USER", "Pausado");
      }

      if (pendingSeek) {
        var landed = Math.abs(snap.t - pendingSeek.target) < 1.5;
        if (landed && snap.s !== 3) pendingSeek = null;
        else if (t - pendingSeek.at > 4000) {
          if (pendingSeek.tries < 3) return seek(pendingSeek.target, true);
          pendingSeek = null;
        } else return;
      }

      if (snap.id && snap.id !== s.v) {
        // Outro vídeo (ex.: fim de playlist do YouTube): volta para o nosso.
        return loadSeg(s);
      }

      if (snap.s === 0) return onSegmentEnd(true);
      if (snap.s === 3) return set("BUFFERING", "Carregando…");
      if (snap.s === -1 || snap.s === 5 || snap.s === 2) {
        if (t - lastPlayAt > 3000) { lastPlayAt = t; try { yt.playVideo(); } catch (x) {} }
        return set("WAITING_PLAYER", "Abrindo o vídeo…");
      }
      if (snap.s !== 1) return;

      if (!playingSince) playingSince = t;
      if (recoveries && t - playingSince > 60000) recoveries = 0;
      var start = s.s / 1000;
      var end = endOf(s, snap.d);
      if (s.e != null && snap.d > 0 && start >= snap.d) {
        failed = true;
        set("FAILED", "O início do trecho (" + fmt(s.s) + ") passa do fim do vídeo (" + fmt(snap.d * 1000) + ").");
        showBar(0);
        return;
      }
      if (snap.t < start - 1.5) return seek(start, false);
      if (end != null && snap.t >= end - 0.04) return onSegmentEnd(false);
      set("PLAYING", "Reproduzindo em loop");
    }

    return {
      start: function (p) {
        plan = p; index = 0; loops = 0; userPaused = false; finished = false; failed = false;
        pendingSeek = null; recoveries = 0; nextRecoveryAt = 0; playingSince = 0; lastError = null;
        pendingLoad = { id: p.segments[0].v, at: now(), tries: 1 };
        loadingSince = now();
        set("LOADING", "Carregando vídeo…");
        if (timer) clearTimeout(timer);
        timer = setTimeout(tick, 300);
      },
      setLoading: function (msg) { set("LOADING", msg); },
      stop: function () {
        plan = null; if (timer) clearTimeout(timer); timer = null;
        set("IDLE", "Parada");
      },
      pause: function () {
        if (!plan) return;
        userPaused = true; pauseCmdAt = now();
        try { yt.pauseVideo(); } catch (e) {}
        set("PAUSED_BY_USER", "Pausado");
        showBar(0);
      },
      resume: function () {
        if (!plan) return;
        if (finished || failed) return this.restart();
        userPaused = false; lastPlayAt = now();
        try { yt.playVideo(); } catch (e) {}
        showBar(3000);
      },
      togglePause: function () { if (userPaused || finished || failed) this.resume(); else this.pause(); },
      restart: function () {
        if (!plan) return;
        finished = false; failed = false; userPaused = false; recoveries = 0; lastError = null;
        var snap = snapshot();
        if (snap && snap.id === seg().v) seek(seg().s / 1000, true); else loadSeg(seg());
        showBar(3000);
      },
      jump: function (delta) {
        if (!plan) return;
        var n = plan.segments.length;
        if (n < 2) return this.restart();
        index = (index + delta + n) % n;
        finished = false; failed = false; userPaused = false;
        loadSeg(seg());
        showBar(4000);
      },
      state: function () {
        var snap = plan ? snapshot() : null;
        var s = seg();
        return {
          active: !!plan, status: status, message: message, loops: loops,
          position: snap ? snap.t : 0, cloudId: s ? s.c || null : null,
          index: index, count: plan ? plan.segments.length : 0, seg: s, title: plan ? plan.title : "",
        };
      },
    };
  })();

  // =========================================================== barra do player

  var barTimer = null;
  function showBar(ms) {
    $("bar").className = "bar";
    updateBar();
    if (barTimer) clearTimeout(barTimer);
    barTimer = ms ? setTimeout(hideBar, ms) : null;
  }
  function hideBar() { $("bar").className = "bar hidden"; }
  function updateBar() {
    var st = loop.state();
    if (!st.active) return;
    var s = st.seg;
    $("barTitle").textContent = (st.count > 1 ? "🔁 " + st.title + " — " : "") + (s && s.t ? s.t : st.title || "");
    $("barInfo").textContent = (st.count > 1 ? "Vídeo " + (st.index + 1) + " de " + st.count + "  ·  " : "") +
      st.message + "  ·  trecho " + fmt(s ? s.s : 0) + " – " + fmt(s ? s.e : null) + "  ·  volta " + st.loops;
  }

  // =========================================================== controle remoto

  function playerVisible() { return $("playerScreen").className.indexOf("hidden") < 0; }

  // Na LG o botão Voltar do controle volta no histórico (como no navegador): ao sair do
  // player, ou ao voltar da página de login do Google, cai aqui.
  window.addEventListener("popstate", function () {
    if (playerVisible()) stopPlayback();
    if (loginVisible()) hideLogin();
  });
  var IS_WEBOS = /Web0S|webOS/i.test(navigator.userAgent) || /[?&]app=webos/.test(location.search);

  function back() {
    // Na LG, o próprio sistema chama history.back(); por garantia, para depois de 400 ms.
    if (IS_WEBOS) {
      setTimeout(function () { if (playerVisible()) stopPlayback(); }, 400);
      return;
    }
    if (history.state && history.state.player) history.back();
    else stopPlayback();
  }

  // ---------------- login no YouTube (Premium no player incorporado)

  function loginVisible() { return $("login").className.indexOf("hidden") < 0; }
  function askLogin() { $("login").className = "login-panel"; }
  function hideLogin() { $("login").className = "login-panel hidden"; }
  function goLogin() {
    // Depois de entrar, o YouTube mostra a página da assinatura (dá para conferir o Premium).
    var next = "https://www.youtube.com/signin?action_handle_signin=true&app=desktop&hl=pt-BR&next=%2Fpaid_memberships";
    location.href = "https://accounts.google.com/ServiceLogin?service=youtube&uilel=3&passive=true&hl=pt-BR&continue=" +
      encodeURIComponent(next);
  }

  document.addEventListener("keydown", function (ev) {
    var k = ev.keyCode;
    if (loginVisible()) {
      if (k === K.OK) goLogin();
      else if (k === K.BACK || k === K.ESC || k === K.BKSP) hideLogin();
      ev.preventDefault();
      return;
    }
    if (playerVisible()) {
      if (k === K.BACK || k === K.ESC || k === K.BKSP || k === K.STOP) { back(); ev.preventDefault(); return; }
      if (k === K.OK || k === K.PLAYPAUSE) loop.togglePause();
      else if (k === K.PLAY) loop.resume();
      else if (k === K.PAUSE) loop.pause();
      else if (k === K.RIGHT) loop.jump(1);
      else if (k === K.LEFT) loop.jump(-1);
      else showBar(5000);
      ev.preventDefault();
      return;
    }
    if (k === K.RIGHT) setFocus(focusIndex + 1);
    else if (k === K.LEFT) setFocus(focusIndex - 1);
    else if (k === K.DOWN) setFocus(focusIndex + COLS);
    else if (k === K.UP) setFocus(focusIndex - COLS);
    else if (k === K.OK) pick(focusIndex);
    else return;
    ev.preventDefault();
  }, true);

  $("shield").onclick = function () { loop.togglePause(); };

  // A cada mudança visível no player, manda o status logo (o celular mostra).
  setInterval(function () {
    var st = loop.state();
    var key = st.status + "|" + st.cloudId + "|" + st.loops;
    if (key !== lastStatusKey && now() - lastStatusAt >= 2000) reportStatus(false);
    if (st.active && $("bar").className === "bar") updateBar();
  }, 1000);

  // =========================================================== início

  // Telas pensadas em 1920 px; TVs que abrem o app em 1280 px recebem a mesma tela, reduzida.
  function fitScreen() {
    var w = window.innerWidth || 1920;
    document.body.style.zoom = w >= 1900 ? "" : String(w / 1920);
  }
  fitScreen();
  window.addEventListener("resize", fitScreen);

  var DEMO = null;
  (function () {
    var m = /[?&]demo=([^&]+)/.exec(location.search);
    if (!m) return;
    DEMO = decodeURIComponent(m[1]).split(";").map(function (p, i) {
      var a = p.split(",");
      var v = { id: "demo" + i, youtube_id: a[0], title: "Teste " + (i + 1), start_ms: (+a[1] || 0) * 1000,
        end_ms: a[2] ? +a[2] * 1000 : null, mode: "SEGMENT_INFINITE", visible: true };
      return v;
    });
  })();

  window.meuLoop = { loop: loop, state: function () { return loop.state(); }, ui: function () { return ui; } };

  if (DEMO) {
    videos = DEMO;
    playlists = DEMO.length > 1 ? [{ id: "demo", title: "Sequência de teste", video_ids: DEMO.map(function (v) { return v.id; }), visible: true }] : [];
    ui = { phase: "PAIRED", family: "Modo de teste", tvName: "sem nuvem" };
    renderHome();
  } else if (!BASE || !KEY) {
    $("status").textContent = "A nuvem não está configurada.";
  } else {
    loadCache();
    renderHome();
    cycleSafe();
  }
})();
