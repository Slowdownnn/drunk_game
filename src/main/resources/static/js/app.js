(() => {
  'use strict';

  const STORAGE_KEY = 'tipsy_session_v1';
  const NICK_KEY = 'tipsy_last_nickname';
  const THEME_KEY = 'tipsy_theme_v1';

  const AVATAR_COLORS = [
    '#007AFF', '#5856D6', '#FF9500', '#34C759',
    '#FF2D55', '#AF52DE', '#00C7BE', '#FF6B35'
  ];

  const GAME_ICONS = {
    blind_777: {
      tint: 'indigo',
      svg: `<svg viewBox="0 0 24 24" fill="none">
        <circle cx="12" cy="13" r="7.5" stroke="currentColor" stroke-width="2"/>
        <path d="M9.5 3H14.5M12 3V5.5M12 13L15.2 10.2" stroke="currentColor" stroke-width="2" stroke-linecap="round"/>
      </svg>`
    },
    reaction_light: {
      tint: 'mint',
      svg: `<svg viewBox="0 0 24 24" fill="none">
        <path d="M13 3L6 13.5H12.5L11 21L18 10.5H11.5L13 3Z" stroke="currentColor" stroke-width="2" stroke-linejoin="round"/>
      </svg>`
    },
    greedy_cup: {
      tint: 'amber',
      svg: `<svg viewBox="0 0 24 24" fill="none">
        <path d="M6.5 5H17.5L16.3 16.5C16.08 18.5 14.4 20 12.38 20H11.62C9.6 20 7.92 18.5 7.7 16.5L6.5 5Z" stroke="currentColor" stroke-width="2" stroke-linejoin="round"/>
        <path d="M7.3 12.2C9.5 11.2 11 13.1 12.5 12.2C14 11.3 15.2 13 16.7 12.2" stroke="currentColor" stroke-width="1.8" stroke-linecap="round"/>
      </svg>`
    },
    bomb_pass: {
      tint: 'coral',
      svg: `<svg viewBox="0 0 24 24" fill="none">
        <circle cx="11" cy="14" r="6.5" stroke="currentColor" stroke-width="2"/>
        <path d="M15.2 8.8L17.2 6.8M17.5 4.2L18 5.8M20.2 6.8L18.6 7.2" stroke="currentColor" stroke-width="2" stroke-linecap="round"/>
      </svg>`
    },
    shady_vote: {
      tint: 'blue',
      svg: `<svg viewBox="0 0 24 24" fill="none">
        <rect x="4" y="4.5" width="16" height="15" rx="3.5" stroke="currentColor" stroke-width="2"/>
        <path d="M8.5 12.2L11 14.7L15.8 9.5" stroke="currentColor" stroke-width="2.1" stroke-linecap="round" stroke-linejoin="round"/>
      </svg>`
    },
    high_low: {
      tint: 'purple',
      svg: `<svg viewBox="0 0 24 24" fill="none">
        <rect x="5" y="3.5" width="14" height="17" rx="2.5" stroke="currentColor" stroke-width="2"/>
        <path d="M12 8.5L15 12L12 15.5L9 12L12 8.5Z" stroke="currentColor" stroke-width="1.8" stroke-linejoin="round"/>
      </svg>`
    },
    team_sync: {
      tint: 'teal',
      svg: `<svg viewBox="0 0 24 24" fill="none">
        <circle cx="8.5" cy="9" r="3" stroke="currentColor" stroke-width="2"/>
        <circle cx="15.5" cy="9" r="3" stroke="currentColor" stroke-width="2"/>
        <path d="M3.5 18C4.2 15.5 6.2 14.2 8.5 14.2C10.8 14.2 12.8 15.5 13.5 18" stroke="currentColor" stroke-width="2" stroke-linecap="round"/>
        <path d="M13 14.8C13.8 14.4 14.6 14.2 15.5 14.2C17.8 14.2 19.8 15.5 20.5 18" stroke="currentColor" stroke-width="2" stroke-linecap="round"/>
      </svg>`
    },
    number_clash: {
      tint: 'orange',
      svg: `<svg viewBox="0 0 24 24" fill="none">
        <path d="M9 4L7 20M17 4L15 20M4.5 9.5H20M3.5 14.5H19" stroke="currentColor" stroke-width="2.1" stroke-linecap="round"/>
      </svg>`
    },
    silent_actor: {
      tint: 'rose',
      svg: `<svg viewBox="0 0 24 24" fill="none">
        <path d="M2.5 12C4.6 7.8 8 5.5 12 5.5C16 5.5 19.4 7.8 21.5 12C19.4 16.2 16 18.5 12 18.5C8 18.5 4.6 16.2 2.5 12Z" stroke="currentColor" stroke-width="2" stroke-linejoin="round"/>
        <circle cx="12" cy="12" r="3" stroke="currentColor" stroke-width="2"/>
      </svg>`
    }
  };

  const Sound = {
    ctx: null,
    unlocked: false,
    unlock() {
      if (this.unlocked) return;
      const AudioCtx = window.AudioContext || window.webkitAudioContext;
      if (!AudioCtx) return;
      if (!this.ctx) this.ctx = new AudioCtx();
      if (this.ctx.state === 'suspended') this.ctx.resume();
      this.unlocked = true;
    },
    tone(freq, durationSec, type = 'sine', gainVal = 0.07) {
      if (!this.ctx) return;
      try {
        const now = this.ctx.currentTime;
        const osc = this.ctx.createOscillator();
        const gain = this.ctx.createGain();
        osc.type = type;
        osc.frequency.setValueAtTime(freq, now);
        gain.gain.setValueAtTime(gainVal, now);
        gain.gain.exponentialRampToValueAtTime(0.0008, now + durationSec);
        osc.connect(gain);
        gain.connect(this.ctx.destination);
        osc.start(now);
        osc.stop(now + durationSec);
      } catch (_) {}
    },
    tap() {
      this.tone(620, 0.045, 'sine', 0.06);
    },
    tick(urgent = false) {
      this.tone(urgent ? 920 : 640, 0.038, 'triangle', urgent ? 0.12 : 0.065);
    },
    settle() {
      this.tone(440, 0.09, 'sine', 0.09);
      setTimeout(() => this.tone(660, 0.14, 'sine', 0.09), 65);
    },
    reveal() {
      this.tone(392, 0.08, 'triangle', 0.08);
      setTimeout(() => this.tone(523.25, 0.12, 'triangle', 0.09), 90);
      setTimeout(() => this.tone(659.25, 0.16, 'sine', 0.1), 190);
    },
    alert() {
      this.tone(210, 0.24, 'sawtooth', 0.14);
    }
  };

  function canVibrateNow() {
    if (App.role === 'DISPLAY') return false;
    if (typeof navigator === 'undefined' || typeof navigator.vibrate !== 'function') return false;
    if (navigator.userActivation && !navigator.userActivation.hasBeenActive) return false;
    return true;
  }

  function triggerHapticFlash(pattern, flash = true) {
    if (canVibrateNow()) {
      try { navigator.vibrate(pattern); } catch (_) {}
    }
    if (flash) {
      const el = document.getElementById('flash-overlay');
      el.classList.add('is-active');
      setTimeout(() => el.classList.remove('is-active'), 260);
    }
  }

  const App = {
    ws: null,
    reconnectTimer: null,
    connectTimeoutTimer: null,
    wakeProbeTimer: null,
    pingTimer: null,
    httpSyncTimer: null,
    httpSyncInFlight: false,
    httpSyncAbort: null,
    bombTickTimer: null,
    countdownTimer: null,
    pwCountdownTimer: null,
    qvCountdownTimer: null,
    manualExit: false,
    reconnecting: false,
    reconnectAttempt: 0,
    isBackgrounded: false,

    roomCode: '',
    role: 'PLAYER',
    playerId: null,
    playerToken: null,
    nickname: '',
    isHost: false,

    phaseVersion: 0,
    lastRxAt: 0,
    lastHttpOkAt: 0,
    lastSnapshotSeq: 0,
    serverOffsetMs: 0,
    snapshot: null,
    availableGamesCache: [],
    lanUrls: [],

    uiRoundKey: '',
    stageDomSig: '',
    lastSummaryRevealKey: '',
    selectedMemberTarget: null,
    blindHoldStartPerf: null,
    blindAnimFrame: null,
    cupHoldStartPerf: null,
    cupAnimFrame: null,
    greenShownPerf: null,
    lastReactionSignal: '',
    lastSilentPhase: '',

    shadyModePref: 'AUTO',
    playlistIntensityPref: 'WILD',
    pwSelectedTargetId: null,
    promptCatPref: 'SHADY_VOTE',
    libraryCatPref: 'SHADY_VOTE',
    reportTabPref: 'ledger',
    voiceEnabled: false,
    promptPacks: [
      { code: 'CLASSIC', name: '经典全开' },
      { code: 'ICEBREAKER', name: '微醺破冰' },
      { code: 'ROAST', name: '熟人互撕' },
      { code: 'LOVE', name: '暧昧升温' },
      { code: 'OFFICE', name: '打工人吐槽' }
    ],
    displayQrRoomCode: '',
    lastSpokenKey: ''
  };

  function speakDealer(text) {
    if (App.role !== 'DISPLAY' || !App.voiceEnabled || !text) return;
    if (!('speechSynthesis' in window)) return;
    try {
      window.speechSynthesis.cancel();
      const u = new SpeechSynthesisUtterance(text);
      u.lang = 'zh-CN';
      u.rate = 1.06;
      window.speechSynthesis.speak(u);
    } catch (_) {}
  }

  function packNameOf(code) {
    const found = (App.promptPacks || []).find((p) => p.code === code);
    return found ? found.name : (code || '经典全开');
  }

  async function loadPromptPacks() {
    try {
      const res = await fetch('/api/prompts/packs', { cache: 'no-store' });
      if (res.ok) {
        const list = await res.json();
        if (Array.isArray(list) && list.length) {
          App.promptPacks = list;
        }
      }
    } catch (_) {}
  }

  function genReqId() {
    return 'r-' + Math.random().toString(36).slice(2, 9) + Date.now().toString(36).slice(-3);
  }

  function serverNow() {
    return Date.now() + App.serverOffsetMs;
  }

  function avatarColorFor(seatOrIdx) {
    return AVATAR_COLORS[Math.abs((seatOrIdx || 1) - 1) % AVATAR_COLORS.length];
  }

  function initialOf(name) {
    if (!name) return '?';
    return Array.from(name.trim())[0] || '?';
  }

  function showToast(msg, level = 'INFO') {
    const host = document.getElementById('toast-host');
    const div = document.createElement('div');
    div.className = `toast-capsule ${level}`;
    div.textContent = msg;
    host.appendChild(div);
    setTimeout(() => {
      div.classList.add('is-leaving');
      setTimeout(() => div.remove(), 230);
    }, 2300);
  }

  function applyTheme(theme) {
    const isDark = theme === 'dark';
    document.documentElement.setAttribute('data-theme', isDark ? 'dark' : 'light');
    const meta = document.querySelector('meta[name="theme-color"]');
    if (meta) meta.setAttribute('content', isDark ? '#000000' : '#f2f2f7');
    localStorage.setItem(THEME_KEY, isDark ? 'dark' : 'light');
  }

  function openSheet(id) {
    const el = document.getElementById(id);
    if (!el) return;
    el.classList.add('is-open');
    el.setAttribute('aria-hidden', 'false');
  }

  function closeSheet(id) {
    const el = document.getElementById(id);
    if (!el) return;
    el.classList.remove('is-open');
    el.setAttribute('aria-hidden', 'true');
  }

  function saveSession() {
    try { localStorage.removeItem(STORAGE_KEY); } catch (_) {}
    if (App.roomCode && (App.playerToken || App.role === 'DISPLAY')) {
      try {
        sessionStorage.setItem(STORAGE_KEY, JSON.stringify({
          roomCode: App.roomCode,
          role: App.role,
          playerToken: App.playerToken,
          nickname: App.nickname
        }));
      } catch (_) {}
    }
    if (App.nickname && App.role === 'PLAYER') {
      try { localStorage.setItem(NICK_KEY, App.nickname); } catch (_) {}
    }
  }

  function clearSavedSession() {
    try { sessionStorage.removeItem(STORAGE_KEY); } catch (_) {}
    try { localStorage.removeItem(STORAGE_KEY); } catch (_) {}
  }

  function loadSavedSession() {
    try {
      const raw = sessionStorage.getItem(STORAGE_KEY);
      return raw ? JSON.parse(raw) : null;
    } catch (_) {
      return null;
    }
  }

  function getReconnectCredentials() {
    if (App.roomCode && (App.playerToken || App.role === 'DISPLAY')) {
      return {
        roomCode: App.roomCode,
        role: App.role,
        playerToken: App.playerToken,
        nickname: App.nickname
      };
    }
    return loadSavedSession();
  }

  function computeBackoffDelayMs(overrideMs) {
    if (typeof overrideMs === 'number' && overrideMs > 0) {
      return Math.round(overrideMs * (0.85 + Math.random() * 0.3));
    }
    const attempt = App.reconnectAttempt++;
    const baseMs = Math.min(15000, 1000 * Math.pow(2, attempt));
    return Math.round(baseMs * (0.85 + Math.random() * 0.3));
  }

  function scheduleReconnect(overrideMs) {
    clearTimeout(App.reconnectTimer);
    App.reconnectTimer = null;
    if (App.manualExit || App.isBackgrounded || document.visibilityState === 'hidden') {
      return;
    }
    const creds = getReconnectCredentials();
    if (!creds || !creds.roomCode || (!creds.playerToken && creds.role !== 'DISPLAY')) {
      return;
    }
    const delayMs = computeBackoffDelayMs(overrideMs);
    App.reconnectTimer = setTimeout(() => {
      if (App.manualExit || App.isBackgrounded || document.visibilityState === 'hidden') {
        return;
      }
      const latest = getReconnectCredentials();
      if (latest && latest.roomCode && (latest.playerToken || latest.role === 'DISPLAY')) {
        connectAndEnter('RECONNECT', latest);
      }
    }, delayMs);
  }

  function forceReconnectNow() {
    if (App.manualExit || App.isBackgrounded || document.visibilityState === 'hidden') return;
    const creds = getReconnectCredentials();
    if (!creds || !creds.roomCode || (!creds.playerToken && creds.role !== 'DISPLAY')) {
      return;
    }
    connectAndEnter('RECONNECT', creds);
  }

  function connectAndEnter(mode, params) {
    Sound.unlock();
    App.manualExit = false;
    App.isBackgrounded = false;
    if (mode === 'JOIN') {
      App.reconnectAttempt = 0;
    }
    App.reconnecting = (mode === 'RECONNECT');
    clearTimeout(App.reconnectTimer);
    App.reconnectTimer = null;
    clearTimeout(App.connectTimeoutTimer);
    App.connectTimeoutTimer = null;
    clearTimeout(App.wakeProbeTimer);
    App.wakeProbeTimer = null;
    stopPingLoop();

    if (App.ws) {
      const prev = App.ws;
      prev.onopen = prev.onmessage = prev.onclose = prev.onerror = null;
      try { prev.close(); } catch (_) {}
    }

    const proto = location.protocol === 'https:' ? 'wss:' : 'ws:';
    const ws = new WebSocket(`${proto}//${location.host}/ws`);
    App.ws = ws;

    App.connectTimeoutTimer = setTimeout(() => {
      if (App.ws === ws && ws.readyState === WebSocket.CONNECTING) {
        try { ws.close(); } catch (_) {}
        scheduleReconnect();
      }
    }, 4500);

    ws.onopen = () => {
      if (App.ws !== ws) return;
      clearTimeout(App.connectTimeoutTimer);
      App.connectTimeoutTimer = null;
      App.reconnecting = false;
      App.reconnectAttempt = 0;
      App.lastRxAt = Date.now();
      setConnIndicator('online');
      if (mode === 'RECONNECT') {
        sendWs('RECONNECT', {
          roomCode: params.roomCode,
          playerToken: params.playerToken,
          role: params.role || 'PLAYER'
        });
      } else {
        sendWs('JOIN', {
          roomCode: params.roomCode,
          nickname: params.nickname,
          role: params.role || 'PLAYER'
        });
      }
      startPingLoop();
    };

    ws.onmessage = (ev) => {
      if (App.ws !== ws) return;
      App.lastRxAt = Date.now();
      try {
        handleServerEnvelope(JSON.parse(ev.data));
      } catch (e) {
        console.error(e);
      }
    };

    ws.onerror = () => {
      if (App.ws !== ws) return;
    };

    ws.onclose = (ev) => {
      if (App.ws !== ws) return;
      clearTimeout(App.connectTimeoutTimer);
      App.connectTimeoutTimer = null;
      if (Date.now() - App.lastHttpOkAt > 3000) {
        setConnIndicator(App.isBackgrounded ? 'away' : 'offline');
      }
      stopPingLoop();
      if (ev && ev.code === 4001) {
        clearSavedSession();
        App.roomCode = '';
        App.playerToken = null;
        App.lastSnapshotSeq = 0;
        showToast('该座位已在其他页面连接', 'WARN');
        switchScreen('entry');
        return;
      }
      if (!App.manualExit && !App.isBackgrounded && document.visibilityState !== 'hidden') {
        scheduleReconnect();
      }
    };
  }

  const ACTION_TYPES = new Set([
    'ROOM_COMMAND',
    'GAME_ACTION',
    'USE_ITEM',
    'REPORT_QUEST',
    'SUBMIT_PROMPT',
    'RENAME'
  ]);

  async function dispatchViaHttp(envObj) {
    if (App.manualExit || !App.roomCode) return;
    try {
      const headers = { 'Content-Type': 'application/json' };
      if (App.playerToken) {
        headers['X-Player-Token'] = App.playerToken;
      }
      const res = await fetch(`/api/rooms/${encodeURIComponent(App.roomCode)}/dispatch`, {
        method: 'POST',
        headers,
        body: JSON.stringify(envObj),
        cache: 'no-store'
      });
      if (res.ok) {
        const replyEnv = await res.json();
        App.lastRxAt = Date.now();
        setConnIndicator(true);
        handleServerEnvelope(replyEnv);
      } else if (res.status === 404 || res.status === 400) {
        const errBody = await res.json().catch(() => null);
        if (errBody) {
          handleServerEnvelope({ type: 'ERROR', payload: errBody });
        }
      }
    } catch (_) {
    }
  }

  function sendWs(type, payload) {
    const envObj = {
      type,
      reqId: genReqId(),
      phaseVersion: App.phaseVersion,
      clientTime: Date.now(),
      payload
    };

    if (!ACTION_TYPES.has(type)) {
      if (!App.ws || App.ws.readyState !== WebSocket.OPEN) {
        showToast('正在恢复连接...', 'WARN');
        forceReconnectNow();
        return;
      }
      App.ws.send(JSON.stringify(envObj));
      return;
    }

    if (!App.ws || App.ws.readyState !== WebSocket.OPEN) {
      dispatchViaHttp(envObj);
      forceReconnectNow();
      return;
    }

    const seqBefore = App.lastSnapshotSeq;
    const rxBefore = App.lastRxAt;
    try {
      App.ws.send(JSON.stringify(envObj));
    } catch (_) {
      dispatchViaHttp(envObj);
      return;
    }
    setTimeout(() => {
      if (!App.manualExit && App.roomCode
          && App.lastSnapshotSeq === seqBefore && App.lastRxAt === rxBefore) {
        dispatchViaHttp(envObj);
      }
    }, 280);
  }

  function startPingLoop() {
    stopPingLoop();
    const sendPingPacket = () => {
      if (App.ws && App.ws.readyState === WebSocket.OPEN) {
        App.ws.send(JSON.stringify({
          type: 'PING',
          reqId: genReqId(),
          clientTime: Date.now(),
          payload: {}
        }));
      }
    };
    sendPingPacket();
    App.pingTimer = setInterval(() => {
      if (!App.ws || App.ws.readyState !== WebSocket.OPEN) {
        return;
      }
      if (App.lastRxAt > 0 && (Date.now() - App.lastRxAt > 22000)) {
        forceReconnectNow();
        return;
      }
      sendPingPacket();
    }, 8000);
  }

  function stopPingLoop() {
    if (App.pingTimer) {
      clearInterval(App.pingTimer);
      App.pingTimer = null;
    }
  }

  async function pullHttpSyncOnce() {
    if (App.manualExit || App.isBackgrounded || document.visibilityState === 'hidden' || !App.roomCode || App.httpSyncInFlight) {
      return;
    }
    if (App.role !== 'DISPLAY' && !App.playerToken) {
      return;
    }
    App.httpSyncInFlight = true;
    const abortCtrl = typeof AbortController !== 'undefined' ? new AbortController() : null;
    App.httpSyncAbort = abortCtrl;
    try {
      const headers = {};
      if (App.playerToken) {
        headers['X-Player-Token'] = App.playerToken;
      }
      const url = `/api/rooms/${encodeURIComponent(App.roomCode)}/sync`
        + `?sinceSeq=${encodeURIComponent(App.lastSnapshotSeq)}`
        + `&role=${encodeURIComponent(App.role || 'PLAYER')}`;
      const res = await fetch(url, {
        headers,
        cache: 'no-store',
        signal: abortCtrl ? abortCtrl.signal : undefined
      });
      if (App.isBackgrounded || document.visibilityState === 'hidden') {
        return;
      }
      if (res.status === 204) {
        App.lastHttpOkAt = Date.now();
        setConnIndicator('online');
        return;
      }
      if (res.status === 200) {
        const env = await res.json();
        if (App.isBackgrounded || document.visibilityState === 'hidden') {
          return;
        }
        App.lastRxAt = Date.now();
        App.lastHttpOkAt = Date.now();
        setConnIndicator('online');
        handleServerEnvelope(env);
        return;
      }
      if (res.status === 404 || res.status === 400) {
        const errBody = await res.json().catch(() => null);
        if (errBody && (errBody.code === 1001 || errBody.code === 1003)) {
          handleServerEnvelope({ type: 'ERROR', payload: errBody });
        }
      }
    } catch (err) {
      if (err && err.name === 'AbortError') {
        return;
      }
      if (!App.isBackgrounded && (!App.ws || App.ws.readyState !== WebSocket.OPEN)) {
        setConnIndicator('offline');
      }
    } finally {
      if (App.httpSyncAbort === abortCtrl) {
        App.httpSyncAbort = null;
      }
      App.httpSyncInFlight = false;
    }
  }

  function startHttpSyncLoop() {
    stopHttpSyncLoop();
    if (App.manualExit || App.isBackgrounded || document.visibilityState === 'hidden' || !App.roomCode) {
      return;
    }
    const tick = async () => {
      if (App.manualExit || App.isBackgrounded || document.visibilityState === 'hidden' || !App.roomCode) {
        return;
      }
      await pullHttpSyncOnce();
      if (!App.manualExit && !App.isBackgrounded && document.visibilityState !== 'hidden' && App.roomCode) {
        const status = App.snapshot ? App.snapshot.roomStatus : 'LOBBY';
        const delay = (status === 'IN_GAME' || status === 'PENALTY_WINDOW') ? 500 : 850;
        App.httpSyncTimer = setTimeout(tick, delay);
      }
    };
    App.httpSyncTimer = setTimeout(tick, 450);
  }

  function stopHttpSyncLoop() {
    if (App.httpSyncTimer) {
      clearTimeout(App.httpSyncTimer);
      App.httpSyncTimer = null;
    }
    if (App.httpSyncAbort) {
      try { App.httpSyncAbort.abort(); } catch (_) {}
      App.httpSyncAbort = null;
    }
    App.httpSyncInFlight = false;
  }

  function enterBackgroundAway() {
    if (App.isBackgrounded) return;
    App.isBackgrounded = true;

    // 重置可能卡住的长按动画与后台耗电定时器
    App.blindHoldStartPerf = null;
    App.cupHoldStartPerf = null;
    cancelAnimationFrame(App.blindAnimFrame);
    cancelAnimationFrame(App.cupAnimFrame);
    App.stageDomSig = '';

    clearTimeout(App.reconnectTimer);
    App.reconnectTimer = null;
    clearTimeout(App.connectTimeoutTimer);
    App.connectTimeoutTimer = null;
    clearTimeout(App.wakeProbeTimer);
    App.wakeProbeTimer = null;
    stopPingLoop();
    stopHttpSyncLoop();
    stopBombHeartbeat();
    clearInterval(App.countdownTimer);
    clearInterval(App.pwCountdownTimer);
    clearInterval(App.qvCountdownTimer);

    if (App.manualExit || !App.roomCode) {
      return;
    }

    setConnIndicator('away');

    if (App.ws) {
      const sock = App.ws;
      App.ws = null;
      sock.onopen = sock.onmessage = sock.onclose = sock.onerror = null;
      if (sock.readyState === WebSocket.OPEN) {
        try {
          sock.send(JSON.stringify({
            type: 'AWAY',
            reqId: genReqId(),
            clientTime: Date.now(),
            payload: {}
          }));
        } catch (_) {}
        try { sock.close(1000, 'AWAY'); } catch (_) {}
        return;
      }
      try { sock.close(); } catch (_) {}
    }

    if (App.role === 'PLAYER' && App.playerToken) {
      try {
        fetch(`/api/rooms/${encodeURIComponent(App.roomCode)}/away`, {
          method: 'POST',
          headers: { 'X-Player-Token': App.playerToken },
          keepalive: true
        }).catch(() => {});
      } catch (_) {}
    }
  }

  async function resumeFromBackground() {
    if (App.manualExit || document.visibilityState === 'hidden') {
      return;
    }
    const wasBackgrounded = App.isBackgrounded;
    App.isBackgrounded = false;

    const creds = getReconnectCredentials();
    if (!creds || !creds.roomCode || (!creds.playerToken && creds.role !== 'DISPLAY')) {
      return;
    }
    if (!App.roomCode) {
      App.roomCode = creds.roomCode;
      App.role = creds.role || 'PLAYER';
      App.playerToken = creds.playerToken || null;
      App.nickname = creds.nickname || App.nickname;
    }

    // 1. 回来时先发一次 HTTP /sync 差量拉取最新快照，秒级恢复画面，随后再重连 WebSocket
    if (wasBackgrounded || !App.ws || App.ws.readyState !== WebSocket.OPEN) {
      App.reconnectAttempt = 0;
      await pullHttpSyncOnce();
      if (App.manualExit || App.isBackgrounded || document.visibilityState === 'hidden' || !App.roomCode) {
        return;
      }
      startHttpSyncLoop();
      if (!App.ws || (App.ws.readyState !== WebSocket.OPEN && App.ws.readyState !== WebSocket.CONNECTING)) {
        forceReconnectNow();
      }
      return;
    }

    // 2. 页面原本就在前台（如 focus / online 事件）且 WS 看似存活：探测连通性
    pullHttpSyncOnce();
    const rxBefore = App.lastRxAt;
    try {
      App.ws.send(JSON.stringify({
        type: 'PING',
        reqId: genReqId(),
        clientTime: Date.now(),
        payload: {}
      }));
    } catch (_) {
      forceReconnectNow();
      return;
    }
    clearTimeout(App.wakeProbeTimer);
    App.wakeProbeTimer = setTimeout(() => {
      if (!App.manualExit && !App.isBackgrounded && App.lastRxAt === rxBefore) {
        forceReconnectNow();
      }
    }, 1800);
  }

  function handleVisibilityChange() {
    if (document.visibilityState === 'hidden') {
      enterBackgroundAway();
    } else {
      resumeFromBackground();
    }
  }

  function setConnIndicator(state) {
    const mode = state === 'away' ? 'away' : (state ? 'online' : 'offline');
    document.getElementById('conn-dot').className = 'status-dot ' + mode;
  }

  function handleServerEnvelope(env) {
    if (typeof env.serverTime === 'number' && env.serverTime > 0) {
      if (env.type === 'PONG' && env.payload && env.payload.clientTime) {
        const rtt = Date.now() - env.payload.clientTime;
        App.serverOffsetMs = env.serverTime - (env.payload.clientTime + rtt / 2);
      }
    }
    if (typeof env.phaseVersion === 'number' && env.phaseVersion > 0) {
      App.phaseVersion = env.phaseVersion;
    }

    switch (env.type) {
      case 'PONG': {
        const snapSeq = env.payload && env.payload.snapshotSeq;
        if (snapSeq === -1 && App.roomCode) {
          clearSavedSession();
          App.roomCode = '';
          App.playerToken = null;
          App.lastSnapshotSeq = 0;
          showToast('房间已失效，请重新加入', 'WARN');
          switchScreen('entry');
          break;
        }
        if (typeof snapSeq === 'number' && snapSeq > App.lastSnapshotSeq) {
          setTimeout(() => {
            if (App.ws && App.ws.readyState === WebSocket.OPEN && App.lastSnapshotSeq < snapSeq) {
              sendWs('SYNC', {});
            }
          }, 150);
        }
        break;
      }
      case 'JOIN_ACK': {
        const p = env.payload;
        const isSameRoom = App.roomCode === p.roomCode;
        App.roomCode = p.roomCode;
        App.role = p.role;
        App.playerId = p.playerId;
        if (p.playerToken) App.playerToken = p.playerToken;
        App.nickname = p.nickname || App.nickname;
        App.isHost = !!p.host;
        if (!isSameRoom) {
          App.lastSnapshotSeq = 0;
        }
        document.body.classList.toggle('display-mode', App.role === 'DISPLAY');
        saveSession();
        fetchRoomLanInfo(App.roomCode);
        switchScreen('room');
        startHttpSyncLoop();
        break;
      }
      case 'STATE_SNAPSHOT': {
        if (typeof env.seq === 'number' && env.seq > 0) {
          if (env.seq < App.lastSnapshotSeq) {
            break;
          }
          App.lastSnapshotSeq = env.seq;
        }
        App.snapshot = env.payload;
        App.isHost = !!env.payload.selfIsHost;
        renderRoomSnapshot(env.payload);
        break;
      }
      case 'PENALTY_WINDOW': {
        Sound.tick(true);
        triggerHapticFlash([90, 50, 90], false);
        break;
      }
      case 'PENALTY_FINALIZED': {
        Sound.reveal();
        setTimeout(() => {
          Sound.alert();
          triggerHapticFlash([120, 50, 160], true);
        }, 280);
        if (env.payload && env.payload.penaltyPlan && Array.isArray(env.payload.penaltyPlan.entries) && env.payload.penaltyPlan.entries.length) {
          const spoken = env.payload.penaltyPlan.entries.map((e) => `${e.nickname}喝${e.units}杯`).join('，');
          speakDealer(`本局结算，${spoken}`);
        } else if (env.payload && env.payload.summaryTitle) {
          speakDealer(env.payload.summaryTitle);
        }
        break;
      }
      case 'AWARDS_CEREMONY': {
        Sound.settle();
        if (env.payload) {
          renderReportModalContent(env.payload, App.isHost);
        }
        switchReportTab('awards');
        openSheet('modal-report');
        speakDealer('散场封神榜揭晓！');
        break;
      }
      case 'TOAST': {
        if (env.payload && env.payload.message) {
          showToast(env.payload.message, env.payload.level || 'INFO');
          if (env.payload.message.startsWith('天灾降临') || env.payload.message.includes('打出【')) {
            speakDealer(env.payload.message);
          }
        }
        break;
      }
      case 'ERROR': {
        const code = env.payload ? env.payload.code : 0;
        const msg = env.payload ? env.payload.message : '操作未生效';
        showToast(msg, 'ERROR');
        if (code === 1001 || code === 1003) {
          clearSavedSession();
          App.roomCode = '';
          App.playerToken = null;
          App.lastSnapshotSeq = 0;
          switchScreen('entry');
        } else if (code === 2003) {
          sendWs('SYNC', {});
        }
        break;
      }
    }
  }

  async function fetchRoomLanInfo(code) {
    try {
      const res = await fetch(`/api/rooms/${encodeURIComponent(code)}`);
      if (res.ok) {
        const data = await res.json();
        App.lanUrls = data.lanJoinUrls || [];
      }
    } catch (_) {}
  }

  function switchScreen(which) {
    const isRoom = which === 'room';
    document.getElementById('screen-entry').classList.toggle('is-hidden', isRoom);
    document.getElementById('screen-room').classList.toggle('is-hidden', !isRoom);
    document.getElementById('top-bar').classList.toggle('is-hidden', !isRoom);
    document.getElementById('player-pocket').classList.toggle('is-hidden', !(isRoom && App.role === 'PLAYER'));
    if (!isRoom) {
      stopHttpSyncLoop();
      document.body.classList.remove('bomb-danger-mode', 'display-mode');
      stopBombHeartbeat();
      closeSheet('modal-penalty-window');
      cancelAnimationFrame(App.blindAnimFrame);
      cancelAnimationFrame(App.cupAnimFrame);
      App.stageDomSig = '';
    }
  }

  function playerPresenceOf(p) {
    if (!p) return 'ONLINE';
    if (p.presence) return p.presence;
    return p.online ? 'ONLINE' : 'OFFLINE';
  }

  function renderRoomSnapshot(snap) {
    if (snap.availableGames && snap.availableGames.length) {
      App.availableGamesCache = snap.availableGames;
    }
    document.getElementById('top-room-code').textContent = snap.roomCode;
    document.getElementById('player-pocket').classList.toggle('is-hidden', snap.viewerRole !== 'PLAYER');
    const voiceBtn = document.getElementById('btn-voice-toggle');
    if (voiceBtn) {
      voiceBtn.classList.toggle('is-hidden', snap.viewerRole !== 'DISPLAY');
    }

    const players = snap.players || [];
    const selfPlayer = players.find((p) => p.playerId === snap.selfPlayerId);
    if (selfPlayer && selfPlayer.nickname && selfPlayer.nickname !== App.nickname) {
      App.nickname = selfPlayer.nickname;
      saveSession();
    }
    const seatedCount = players.filter((p) => p.online).length;
    const activeOnlineCount = players.filter((p) => playerPresenceOf(p) === 'ONLINE').length;
    const awayCount = players.filter((p) => playerPresenceOf(p) === 'AWAY').length;
    document.getElementById('seat-count-label').textContent = awayCount > 0
      ? `在座成员 · ${activeOnlineCount} 人在线 · ${awayCount} 人暂离`
      : `在座成员 · ${activeOnlineCount} 人在线`;

    const canRenameNow = snap.viewerRole === 'PLAYER'
      && (snap.roomStatus === 'LOBBY' || snap.roomStatus === 'SUMMARY');
    const strip = document.getElementById('players-strip');
    strip.innerHTML = '';
    players.forEach((p) => {
      const presence = playerPresenceOf(p);
      const isSelf = p.playerId === snap.selfPlayerId;
      const isEditableSelf = isSelf && canRenameNow;
      const isManageable = snap.selfIsHost && !isSelf;
      const chip = document.createElement('div');
      chip.className = 'avatar-chip'
        + (isSelf ? ' self' : '')
        + (isEditableSelf ? ' is-editable' : '')
        + (isManageable ? ' is-manageable' : '')
        + (presence === 'AWAY' ? ' away' : (presence === 'OFFLINE' ? ' offline' : ''));

      const color = avatarColorFor(p.seatNumber);
      const hostBadge = p.host ? `<span class="host-tag">房主</span>` : '';
      const cardBadge = p.itemCount > 0 ? `<span class="card-count-tag">${p.itemCount}卡</span>` : '';
      const presenceBadge = presence === 'AWAY'
        ? `<span class="presence-tag away">暂离</span>`
        : (presence === 'OFFLINE' ? `<span class="presence-tag offline">离线</span>` : '');
      const editHint = isEditableSelf ? `<span class="edit-nick-tag">改名</span>` : '';

      chip.innerHTML = `
        <span class="avatar-circle" style="background:${color};">${escapeHtml(initialOf(p.nickname))}</span>
        <span>${escapeHtml(p.nickname)}</span>
        ${presenceBadge}
        ${cardBadge}
        ${hostBadge}
        ${editHint}
      `;

      if (isEditableSelf) {
        chip.title = '点击修改昵称';
        chip.onclick = () => {
          Sound.tap();
          const inp = document.getElementById('input-rename-nick');
          inp.value = p.nickname || '';
          openSheet('modal-rename');
          setTimeout(() => { inp.focus(); inp.select(); }, 120);
        };
      } else if (isManageable) {
        chip.title = '点击管理该成员（移交房主 / 移出房间）';
        chip.onclick = () => {
          Sound.tap();
          openMemberActionsSheet(p);
        };
      }

      if (snap.selfIsHost && !isSelf && presence !== 'ONLINE') {
        const kick = document.createElement('button');
        kick.className = 'chip-kick-btn';
        kick.type = 'button';
        kick.textContent = '×';
        kick.onclick = (e) => {
          e.stopPropagation();
          sendWs('ROOM_COMMAND', { command: 'KICK_PLAYER', targetPlayerId: p.playerId });
        };
        chip.appendChild(kick);
      }
      strip.appendChild(chip);
    });

    if (snap.displayCount > 0) {
      const d = document.createElement('div');
      d.className = 'avatar-chip';
      d.innerHTML = `<span class="avatar-circle" style="background:#8e8e93;">屏</span><span>公屏 ×${snap.displayCount}</span>`;
      strip.appendChild(d);
    }

    // 渲染全局天灾与加码实时横幅
    renderModifierBanner(snap, players);

    // 渲染暗线全桌验真横幅
    renderQuestVerificationBanner(snap);

    // 渲染底部道具卡槽与暗线胶囊
    if (snap.viewerRole === 'PLAYER') {
      renderPlayerPocket(snap, players);
    }

    // 渲染 6 秒道具响应抽屉
    renderPenaltyWindowSheet(snap, players);

    renderReportModalContent(snap.report, snap.selfIsHost);

    const isLobby = snap.roomStatus === 'LOBBY';
    document.getElementById('view-lobby').classList.toggle('is-hidden', !isLobby);
    document.getElementById('view-stage').classList.toggle('is-hidden', isLobby);

    if (isLobby) {
      document.body.classList.remove('bomb-danger-mode');
      stopBombHeartbeat();
      App.stageDomSig = '';
      renderLobby(snap, seatedCount, activeOnlineCount, awayCount);
    } else {
      renderStage(snap, players);
    }
  }

  function renderModifierBanner(snap, players) {
    const bar = document.getElementById('modifier-banner');
    const mod = snap.activeModifier;
    const bonus = snap.playlist && snap.playlist.roundBonusUnits > 0 ? snap.playlist : null;

    if (!mod && !bonus) {
      bar.classList.add('is-hidden');
      return;
    }
    bar.classList.remove('is-hidden');

    const parts = [];
    if (mod) {
      const desc = mod.forbiddenWord
        ? `禁说「${escapeHtml(mod.forbiddenWord)}」`
        : escapeHtml(mod.announcement);
      parts.push(`<span class="mod-pill">${escapeHtml(mod.name)} · 剩${mod.remainingRounds}局</span><span class="mod-desc">${desc}</span>`);
    }
    if (bonus) {
      parts.push(`<span class="mod-pill boost">加码 +${bonus.roundBonusUnits}杯</span>`);
    }

    let actionBtnHtml = '';
    if (mod && mod.forbiddenWord && snap.viewerRole === 'PLAYER') {
      actionBtnHtml = `<button id="btn-catch-forbidden" class="appstore-get-btn" type="button" style="height:28px;font-size:12px;">抓禁语</button>`;
    } else if (mod && snap.selfIsHost && snap.roomStatus === 'LOBBY') {
      actionBtnHtml = `<button id="btn-clear-mod" class="ios-inline-action" type="button" style="font-size:12px;">移除</button>`;
    }

    bar.innerHTML = `<div class="live-banner-pills">${parts.join('')}</div>${actionBtnHtml}`;

    const catchBtn = document.getElementById('btn-catch-forbidden');
    if (catchBtn) {
      catchBtn.onclick = () => openTargetPicker(
        `抓禁语 · 谁说了「${mod.forbiddenWord}」？`,
        '抓中后对方立即罚喝 0.5 杯',
        players.filter((p) => p.online && p.playerId !== snap.selfPlayerId),
        (targetId) => sendWs('REPORT_QUEST', { action: 'REPORT_FORBIDDEN_WORD', targetPlayerId: targetId })
      );
    }
    const clearBtn = document.getElementById('btn-clear-mod');
    if (clearBtn) {
      clearBtn.onclick = () => sendWs('ROOM_COMMAND', { command: 'CLEAR_MODIFIER' });
    }
  }

  function renderQuestVerificationBanner(snap) {
    const bar = document.getElementById('quest-verify-banner');
    clearInterval(App.qvCountdownTimer);
    const qv = snap.questVerification;
    if (!qv) {
      bar.classList.add('is-hidden');
      return;
    }
    bar.classList.remove('is-hidden');

    const voteActionsHtml = qv.canVote
      ? `<div class="qv-btn-pair">
           <button id="btn-qv-approve" class="qv-btn approve" type="button">认可</button>
           <button id="btn-qv-reject" class="qv-btn reject" type="button">驳回</button>
         </div>`
      : `<span class="caption-muted">${snap.viewerRole === 'PLAYER' ? '已表态或本人等待中' : '等待众人裁定'}</span>`;

    bar.innerHTML = `
      <div class="qv-top">
        <span><strong>${escapeHtml(qv.claimantNickname)}</strong> 宣称完成了暗线</span>
        <span id="qv-cd" class="ios-badge">12s</span>
      </div>
      <div class="qv-task">「${escapeHtml(qv.taskText)}」</div>
      <div class="qv-bottom">
        <span class="caption-muted">认可 ${qv.approveCount} · 驳回 ${qv.rejectCount}（共 ${qv.totalEligibleVoters} 人）</span>
        ${voteActionsHtml}
      </div>
    `;

    const updateCd = () => {
      const cd = document.getElementById('qv-cd');
      if (!cd) return;
      const left = Math.max(0, Math.ceil((qv.deadlineMs - serverNow()) / 1000));
      cd.textContent = `${left}s`;
    };
    updateCd();
    App.qvCountdownTimer = setInterval(updateCd, 400);

    if (qv.canVote) {
      document.getElementById('btn-qv-approve').onclick = () => {
        Sound.tap();
        sendWs('REPORT_QUEST', { action: 'VOTE_QUEST', approve: true });
      };
      document.getElementById('btn-qv-reject').onclick = () => {
        Sound.tap();
        sendWs('REPORT_QUEST', { action: 'VOTE_QUEST', approve: false });
      };
    }
  }

  function renderPlayerPocket(snap, players) {
    const itemsBox = document.getElementById('pocket-items');
    const myItems = snap.myItems || [];
    if (!myItems.length) {
      itemsBox.innerHTML = `<span class="pocket-empty">暂无道具卡（赢下对局即可获得）</span>`;
    } else {
      itemsBox.innerHTML = '';
      myItems.forEach((it) => {
        const pill = document.createElement('button');
        pill.type = 'button';
        const isProactive = it.timing === 'PROACTIVE';
        pill.className = 'item-pass-pill' + (isProactive ? ' proactive' : '');
        pill.textContent = it.name;
        pill.onclick = () => {
          Sound.tap();
          if (isProactive) {
            if (it.requiresTarget) {
              const targets = (players || []).filter((p) =>
                p.online && p.playerId !== snap.selfPlayerId && p.itemCount > 0
              );
              openTargetPicker(
                `打出【${it.name}】`,
                '选择一名手里有道具卡的在座玩家，随机顺走一张',
                targets,
                (targetId) => sendWs('USE_ITEM', { itemInstanceId: it.instanceId, targetPlayerId: targetId })
              );
            } else {
              sendWs('USE_ITEM', { itemInstanceId: it.instanceId });
            }
          } else {
            showToast(`【${it.name}】${it.description}`);
          }
        };
        itemsBox.appendChild(pill);
      });
    }

    const questBtn = document.getElementById('btn-open-quest');
    const hasActiveQuest = snap.myQuest && snap.myQuest.status === 'ACTIVE';
    questBtn.classList.toggle('has-dot', !!hasActiveQuest);

    const promptBtn = document.getElementById('btn-open-prompt');
    if (promptBtn) {
      promptBtn.classList.toggle('has-dot', (snap.pendingCustomPrompts || 0) > 0);
    }
  }

  function renderPenaltyWindowSheet(snap, players) {
    const pw = snap.penaltyWindow;
    clearInterval(App.pwCountdownTimer);

    if (snap.roomStatus !== 'PENALTY_WINDOW' || !pw || !pw.canRespond) {
      closeSheet('modal-penalty-window');
      return;
    }

    const responseCards = (snap.myItems || []).filter((i) => i.timing === 'IN_PENALTY_WINDOW');
    if (!responseCards.length) {
      closeSheet('modal-penalty-window');
      return;
    }

    const others = (players || []).filter((p) => p.online && p.playerId !== snap.selfPlayerId);
    if (!App.pwSelectedTargetId || !others.some((o) => o.playerId === App.pwSelectedTargetId)) {
      App.pwSelectedTargetId = others.length ? others[0].playerId : null;
    }

    const myEntries = ((pw.pendingPlan && pw.pendingPlan.entries) || []).filter((e) => e.playerId === snap.selfPlayerId);
    const totalMyCups = myEntries.reduce((s, e) => s + e.units, 0);
    const pwTags = ((pw.pendingPlan && pw.pendingPlan.causalChain) || []);
    const pwBreakdown = pwTags.length ? `（${pwTags.join(' · ')}）` : '';
    document.getElementById('pw-summary').textContent = `当前即将落到你身上：${totalMyCups} 杯罚酒${pwBreakdown}`;

    const needsTarget = responseCards.some((c) => c.requiresTarget);
    const targetSec = document.getElementById('pw-target-section');
    targetSec.classList.toggle('is-hidden', !(needsTarget && others.length > 0));

    const targetsEl = document.getElementById('pw-targets');
    targetsEl.innerHTML = '';
    others.forEach((p) => {
      const chip = document.createElement('button');
      chip.type = 'button';
      chip.className = 'avatar-chip' + (p.playerId === App.pwSelectedTargetId ? ' target-picked' : '');
      chip.style.cursor = 'pointer';
      chip.innerHTML = `
        <span class="avatar-circle" style="background:${avatarColorFor(p.seatNumber)};">${escapeHtml(initialOf(p.nickname))}</span>
        <span>${escapeHtml(p.nickname)}</span>
      `;
      chip.onclick = () => {
        Sound.tap();
        App.pwSelectedTargetId = p.playerId;
        renderPenaltyWindowSheet(snap, players);
      };
      targetsEl.appendChild(chip);
    });

    const cardsEl = document.getElementById('pw-cards');
    cardsEl.innerHTML = '';
    responseCards.forEach((c) => {
      const btn = document.createElement('button');
      btn.type = 'button';
      btn.className = 'ios-btn ios-btn-filled';
      const targetObj = others.find((o) => o.playerId === App.pwSelectedTargetId);
      const targetSuffix = (c.requiresTarget && targetObj) ? ` → 对 ${targetObj.nickname}` : '';
      btn.textContent = `打出【${c.name}】${targetSuffix}`;
      btn.onclick = () => {
        Sound.tap();
        sendWs('USE_ITEM', {
          itemInstanceId: c.instanceId,
          targetPlayerId: c.requiresTarget ? App.pwSelectedTargetId : null
        });
        closeSheet('modal-penalty-window');
      };
      cardsEl.appendChild(btn);
    });

    const updateCd = () => {
      const cdEl = document.getElementById('pw-countdown');
      if (!cdEl) return;
      const left = Math.max(0, Math.ceil((pw.deadlineMs - serverNow()) / 1000));
      cdEl.textContent = `${left}s`;
    };
    updateCd();
    App.pwCountdownTimer = setInterval(updateCd, 300);

    openSheet('modal-penalty-window');
  }

  function openTargetPicker(title, subtitle, candidates, onPick) {
    document.getElementById('picker-title').textContent = title;
    document.getElementById('picker-sub').textContent = subtitle;
    const grid = document.getElementById('picker-grid');
    grid.innerHTML = '';
    if (!candidates.length) {
      grid.innerHTML = `<p class="caption-muted">场上暂无可选的其他在线玩家</p>`;
    } else {
      candidates.forEach((p) => {
        const btn = document.createElement('button');
        btn.type = 'button';
        btn.className = 'ios-vote-card';
        btn.innerHTML = `
          <span class="avatar-circle" style="background:${avatarColorFor(p.seatNumber)};">${escapeHtml(initialOf(p.nickname))}</span>
          <span>${escapeHtml(p.nickname)}</span>
        `;
        btn.onclick = () => {
          Sound.tap();
          closeSheet('modal-picker');
          onPick(p.playerId);
        };
        grid.appendChild(btn);
      });
    }
    openSheet('modal-picker');
  }

  function openMemberActionsSheet(player) {
    App.selectedMemberTarget = player;
    const presence = playerPresenceOf(player);
    const statusText = presence === 'ONLINE' ? '在线' : (presence === 'AWAY' ? '切后台暂离' : '已离线');
    document.getElementById('member-sheet-title').textContent = `成员操作 · ${player.nickname}`;
    document.getElementById('member-sheet-sub').textContent = `${player.seatNumber} 号座 · ${statusText}`;
    const transferBtn = document.getElementById('btn-member-transfer-host');
    transferBtn.disabled = presence === 'OFFLINE';
    transferBtn.textContent = presence === 'OFFLINE' ? '对方已离线（无法移交房主）' : `移交房主给 ${player.nickname}`;
    openSheet('modal-member-actions');
  }

  function renderLobby(snap, onlineCount, activeOnlineCount = onlineCount, awayCount = 0) {
    const displayHero = document.getElementById('display-lobby-hero');
    if (displayHero) {
      const isDisplay = snap.viewerRole === 'DISPLAY';
      displayHero.classList.toggle('is-hidden', !isDisplay);
      if (isDisplay) {
        document.getElementById('display-big-code').textContent = snap.roomCode;
        if (App.displayQrRoomCode !== snap.roomCode) {
          App.displayQrRoomCode = snap.roomCode;
          document.getElementById('display-qr-img').src = `/api/rooms/${encodeURIComponent(snap.roomCode)}/qrcode.svg`;
        }
        const activePack = packNameOf(snap.playlist && snap.playlist.promptPack);
        const lanText = (App.lanUrls && App.lanUrls.length) ? App.lanUrls[0] : `${location.origin}/r/${snap.roomCode}`;
        const seatMetaText = awayCount > 0
          ? `在线 ${activeOnlineCount} 人 · 暂离 ${awayCount} 人`
          : `在线 ${activeOnlineCount} 人`;
        document.getElementById('display-hero-meta').innerHTML = `
          <span class="effect-chip">${seatMetaText}</span>
          <span class="effect-chip">题包：${escapeHtml(activePack)}</span>
          <span class="effect-chip">${escapeHtml(lanText)}</span>
        `;
      }
    }

    const setupCard = document.getElementById('roguelike-setup-card');
    setupCard.classList.toggle('is-hidden', !snap.selfIsHost);

    if (snap.selfIsHost && snap.playlist) {
      document.getElementById('toggle-modifiers').checked = !!snap.playlist.modifiersEnabled;
      document.getElementById('toggle-quests').checked = !!snap.playlist.autoQuestsEnabled;
      App.playlistIntensityPref = snap.playlist.intensity || App.playlistIntensityPref;
      document.querySelectorAll('#playlist-intensity-seg .ios-seg-btn').forEach((b) => {
        b.classList.toggle('active', b.getAttribute('data-intensity') === App.playlistIntensityPref);
      });
      document.getElementById('btn-start-playlist').disabled = onlineCount < 2;

      const packBar = document.getElementById('prompt-pack-bar');
      if (packBar) {
        const curPack = snap.playlist.promptPack || 'CLASSIC';
        packBar.innerHTML = (App.promptPacks || []).map((p) =>
          `<button type="button" class="pack-chip ${p.code === curPack ? 'active' : ''}" data-pack="${escapeHtml(p.code)}">${escapeHtml(p.name)}</button>`
        ).join('');
        packBar.querySelectorAll('.pack-chip').forEach((btn) => {
          btn.onclick = () => {
            Sound.tap();
            sendWs('ROOM_COMMAND', { command: 'SET_PROMPT_PACK', packCode: btn.getAttribute('data-pack') });
          };
        });
      }
    }

    const titleEl = document.getElementById('lobby-title');
    const randBtn = document.getElementById('btn-random-game');

    if (snap.viewerRole === 'DISPLAY') {
      titleEl.textContent = '桌面公屏已就绪，等待房主开局';
      randBtn.classList.add('is-hidden');
    } else if (snap.selfIsHost) {
      titleEl.textContent = '或单独点选一局';
      randBtn.classList.remove('is-hidden');
      randBtn.disabled = onlineCount < 2;
    } else {
      const hostP = (snap.players || []).find((p) => p.host);
      titleEl.textContent = `等待 ${hostP ? hostP.nickname : '房主'} 开启游戏`;
      randBtn.classList.add('is-hidden');
    }

    const list = document.getElementById('games-list');
    list.innerHTML = '';

    const catalog = (snap.availableGames && snap.availableGames.length)
      ? snap.availableGames
      : (App.availableGamesCache || []);
    catalog.forEach((g) => {
      const ok = onlineCount >= g.minPlayers && onlineCount <= g.maxPlayers;
      const iconSpec = GAME_ICONS[g.id] || GAME_ICONS.blind_777;
      const cell = document.createElement('div');
      cell.className = 'ios-game-cell';

      let segHtml = '';
      if (g.id === 'shady_vote' && snap.selfIsHost) {
        const modes = [
          { k: 'AUTO', label: '随机' },
          { k: 'MAJORITY', label: '最高票喝' },
          { k: 'MINORITY', label: '少数派喝' }
        ];
        segHtml = `<div class="ios-segmented">${modes.map((m) =>
          `<button type="button" class="ios-seg-btn ${App.shadyModePref === m.k ? 'active' : ''}" data-mode="${m.k}">${m.label}</button>`
        ).join('')}</div>`;
      }

      cell.innerHTML = `
        <div class="game-squircle ${iconSpec.tint}">${iconSpec.svg}</div>
        <div class="game-cell-body">
          <div class="game-cell-head">
            <h3 class="game-cell-title">${escapeHtml(g.name)}</h3>
            <span class="game-cell-meta">${g.minPlayers}–${g.maxPlayers} 人</span>
          </div>
          <p class="game-cell-desc">${escapeHtml(g.shortRule)}</p>
          ${segHtml}
        </div>
      `;

      cell.querySelectorAll('.ios-seg-btn').forEach((btn) => {
        btn.onclick = () => {
          Sound.tap();
          App.shadyModePref = btn.getAttribute('data-mode');
          renderLobby(snap, onlineCount);
        };
      });

      if (snap.selfIsHost) {
        const startBtn = document.createElement('button');
        startBtn.type = 'button';
        startBtn.className = 'appstore-get-btn';
        startBtn.disabled = !ok;
        startBtn.textContent = ok ? '开始' : `${g.minPlayers}人起`;
        startBtn.onclick = () => {
          Sound.tap();
          const options = g.id === 'shady_vote' ? { mode: App.shadyModePref } : {};
          sendWs('ROOM_COMMAND', { command: 'START_GAME', gameId: g.id, options });
        };
        cell.appendChild(startBtn);
      }

      list.appendChild(cell);
    });
  }

  function renderStage(snap, players) {
    const game = snap.activeGame;
    if (!game) return;

    const roundKey = `${snap.roundNumber}-${game.id}`;
    if (App.uiRoundKey !== roundKey) {
      App.uiRoundKey = roundKey;
      App.stageDomSig = '';
      App.blindHoldStartPerf = null;
      App.cupHoldStartPerf = null;
      App.greenShownPerf = null;
      App.lastReactionSignal = '';
      App.lastSilentPhase = '';
      cancelAnimationFrame(App.blindAnimFrame);
      cancelAnimationFrame(App.cupAnimFrame);
      Sound.settle();
      if (snap.roomStatus === 'IN_GAME') {
        speakDealer(`第${snap.roundNumber}局，${game.name}开始`);
      }
    }

    document.getElementById('stage-round-pill').textContent = `第 ${snap.roundNumber} 局`;
    document.getElementById('stage-game-name').textContent = game.name;
    const ruleEl = document.getElementById('stage-game-rule');
    ruleEl.textContent = game.shortRule;
    ruleEl.classList.toggle('is-hidden', snap.roomStatus !== 'IN_GAME');

    const stageEl = document.getElementById('view-stage');
    if (stageEl) {
      stageEl.classList.toggle('is-summary-stage', snap.roomStatus === 'SUMMARY');
    }

    const hostControls = document.getElementById('stage-host-controls');
    const showHostInGame = !!(snap.selfIsHost && snap.roomStatus === 'IN_GAME');
    hostControls.classList.toggle('is-hidden', !showHostInGame);
    if (showHostInGame) {
      const caps = snap.stageControls || {};
      document.getElementById('btn-host-advance').classList.toggle('is-hidden', !caps.canAdvancePhase);
      document.getElementById('btn-host-skip-turn').classList.toggle('is-hidden', !caps.canSkipTurn);
      document.getElementById('btn-host-reroll').classList.toggle('is-hidden', !caps.canRerollPrompt);
    }

    const spectatorBanner = document.getElementById('spectator-banner');
    if (spectatorBanner) {
      spectatorBanner.classList.toggle('is-hidden', !(snap.selfSpectating && snap.roomStatus === 'IN_GAME'));
    }

    const banner = document.getElementById('penalty-banner');
    const hostBar = document.getElementById('summary-host-bar');
    const seatMap = {};
    (players || []).forEach((p) => { seatMap[p.playerId] = p.seatNumber; });

    if (snap.roomStatus === 'PENALTY_WINDOW' && snap.penaltyWindow) {
      document.body.classList.remove('bomb-danger-mode');
      stopBombHeartbeat();
      banner.classList.remove('is-hidden', 'is-revealing');
      hostBar.classList.add('is-hidden');
      const names = (snap.penaltyWindow.responderNicknames || []).join('、');
      banner.innerHTML = `
        <div class="receipt-waiting">
          <span>等待 <strong>${escapeHtml(names)}</strong> 选择是否使用道具</span>
          <span class="ios-badge">响应中</span>
        </div>
      `;
    } else if (snap.roomStatus === 'SUMMARY') {
      document.body.classList.remove('bomb-danger-mode');
      stopBombHeartbeat();
      banner.classList.remove('is-hidden');
      const revealKey = `${snap.roundNumber}-${game.id}`;
      if (App.lastSummaryRevealKey !== revealKey) {
        App.lastSummaryRevealKey = revealKey;
        banner.classList.remove('is-revealing');
        void banner.offsetWidth;
        banner.classList.add('is-revealing');
      }
      const plan = snap.lastPenaltyPlan;
      const entries = (plan && plan.entries) || [];
      const originEvents = (plan && Array.isArray(plan.originEvents)) ? plan.originEvents : [];
      const originBaseByPlayer = {};
      const distinctOriginBases = [];
      originEvents.forEach((ev) => {
        if (ev && ev.baseUnits > 0) {
          const formatted = String(ev.baseUnits);
          if (!distinctOriginBases.includes(formatted)) distinctOriginBases.push(formatted);
          if (ev.targetPlayerId && originBaseByPlayer[ev.targetPlayerId] == null) {
            originBaseByPlayer[ev.targetPlayerId] = formatted;
          }
        }
      });
      let tags = ((plan && plan.causalChain) || []).slice();
      if (entries.length && !tags.some((t) => String(t).startsWith('基础 ')) && distinctOriginBases.length) {
        tags.unshift(`基础 ${distinctOriginBases.join('/')}杯`);
      }

      if (!entries.length) {
        banner.innerHTML = `<div class="receipt-safe-empty">${escapeHtml(snap.summaryTitle || '本局无人受罚')}</div>`;
      } else {
        const multiBase = distinctOriginBases.length > 1;
        const rowsHtml = entries.map((e, idx) => {
          const color = avatarColorFor(seatMap[e.playerId] || (idx + 1));
          const rowBase = multiBase && originBaseByPlayer[e.playerId]
            ? `基础 ${originBaseByPlayer[e.playerId]}杯 · `
            : '';
          return `
            <div class="receipt-row" style="animation-delay:${Math.min(idx * 90, 360)}ms;">
              <div class="receipt-person">
                <span class="receipt-avatar" style="background:${color};">${escapeHtml(initialOf(e.nickname))}</span>
                <div class="receipt-meta">
                  <div class="receipt-name">${escapeHtml(e.nickname)}</div>
                  <div class="receipt-reason">${escapeHtml(rowBase + (e.reason || ''))}</div>
                </div>
              </div>
              <span class="receipt-cups-badge">喝 ${e.units} 杯</span>
            </div>
          `;
        }).join('');

        const tagsHtml = tags.length
          ? `<div class="receipt-tags">${tags.map((t) => {
              const cls = String(t).startsWith('基础 ') ? 'effect-chip base' : 'effect-chip';
              return `<span class="${cls}">${escapeHtml(t)}</span>`;
            }).join('')}</div>`
          : '';

        banner.innerHTML = `<div class="receipt-list">${rowsHtml}</div>${tagsHtml}`;
      }
      hostBar.classList.toggle('is-hidden', !snap.selfIsHost);

      const nextBtn = document.getElementById('btn-next-random');
      nextBtn.textContent = (snap.playlist && snap.playlist.enabled) ? '下一关（串烧）' : '随机换一个';
    } else {
      banner.classList.add('is-hidden');
      banner.classList.remove('is-revealing');
      hostBar.classList.add('is-hidden');
    }

    const canvas = document.getElementById('game-canvas');
    clearInterval(App.countdownTimer);

    switch (game.id) {
      case 'blind_777':
        stopBombHeartbeat();
        document.body.classList.remove('bomb-danger-mode');
        renderBlind777(canvas, snap);
        break;
      case 'reaction_light':
        stopBombHeartbeat();
        document.body.classList.remove('bomb-danger-mode');
        renderReactionLight(canvas, snap);
        break;
      case 'greedy_cup':
        stopBombHeartbeat();
        document.body.classList.remove('bomb-danger-mode');
        renderGreedyCup(canvas, snap, players);
        break;
      case 'bomb_pass':
        renderBombPass(canvas, snap, players);
        break;
      case 'shady_vote':
        stopBombHeartbeat();
        document.body.classList.remove('bomb-danger-mode');
        renderShadyVote(canvas, snap, players);
        break;
      case 'high_low':
        stopBombHeartbeat();
        document.body.classList.remove('bomb-danger-mode');
        renderHighLow(canvas, snap, players);
        break;
      case 'team_sync':
        stopBombHeartbeat();
        document.body.classList.remove('bomb-danger-mode');
        renderTeamSync(canvas, snap);
        break;
      case 'number_clash':
        stopBombHeartbeat();
        document.body.classList.remove('bomb-danger-mode');
        renderNumberClash(canvas, snap, players);
        break;
      case 'silent_actor':
        stopBombHeartbeat();
        document.body.classList.remove('bomb-danger-mode');
        renderSilentActor(canvas, snap, players);
        break;
      default:
        canvas.innerHTML = `<p class="caption-muted">暂未支持该游戏视图</p>`;
    }
  }

  // --- 游戏 F：高低牌滚雪球 ---
  const HL_RANKS = ['A', '2', '3', '4', '5', '6', '7', '8', '9', '10', 'J', 'Q', 'K'];

  function renderPokerCard(card, extraClass = '') {
    if (!card) return '';
    const redCls = card.red ? 'is-red' : '';
    return `
      <div class="poker-card ${redCls} ${extraClass}">
        <div class="poker-corner"><span>${escapeHtml(card.label)}</span><span>${escapeHtml(card.suit)}</span></div>
        <div class="poker-center-suit">${escapeHtml(card.suit)}</div>
        <div class="poker-corner-bottom"><span>${escapeHtml(card.label)}</span><span>${escapeHtml(card.suit)}</span></div>
      </div>
    `;
  }

  function renderHighLowScale(currentCard, fatalCard) {
    const curRank = currentCard ? currentCard.rank : 0;
    const fatalRank = fatalCard ? fatalCard.rank : 0;
    const ticks = HL_RANKS.map((label, idx) => {
      const rank = idx + 1;
      const cls = ['hl-tick'];
      if (rank === curRank) cls.push('is-current');
      if (fatalRank && rank === fatalRank) cls.push('is-fatal');
      return `<span class="${cls.join(' ')}">${label}</span>`;
    }).join('');

    return `
      <div class="hl-rank-scale" aria-label="点数大小标尺：A最小，K最大">
        <span class="hl-scale-edge">小</span>
        <div class="hl-scale-ticks">${ticks}</div>
        <span class="hl-scale-edge">大</span>
      </div>
    `;
  }

  function renderHighLow(canvas, snap, players) {
    const v = snap.gameView;
    if (!v) return;

    const steps = v.recentSteps || [];
    const renderTrailHtml = (list) => list.length
      ? `<div class="hl-trail">${list.map((s) => {
          const prefix = s.success ? '✓' : '✕';
          const cls = s.success ? 'ok' : 'fail';
          const rel = s.relation || '→';
          const postTag = s.hitPost ? ' 撞柱' : '';
          return `<span class="hl-step-chip ${cls}">${prefix} ${escapeHtml(s.nickname)} ${escapeHtml(s.choiceLabel)} · ${escapeHtml(s.fromCard)} ${escapeHtml(rel)} ${escapeHtml(s.toCard)}${postTag}</span>`;
        }).join('')}</div>`
      : '';

    const scaleHtml = renderHighLowScale(v.currentCard, v.fatalDrawnCard);

    if (v.phase === 'EXPLODED') {
      const lastStep = steps.length ? steps[steps.length - 1] : null;
      let compareHtml = '';
      if (v.fatalDrawnCard && v.currentCard) {
        const rel = lastStep && lastStep.relation
          ? lastStep.relation
          : (v.currentCard.rank < v.fatalDrawnCard.rank ? '<' : (v.currentCard.rank > v.fatalDrawnCard.rank ? '>' : '='));
        const isEqual = rel === '=';
        compareHtml = `
          <div class="hl-compare-badge ${isEqual ? 'is-equal' : ''}">
            <span>${escapeHtml(rel)}</span>
            ${isEqual ? '<span class="hl-compare-sub">撞柱</span>' : ''}
          </div>
          ${renderPokerCard(v.fatalDrawnCard, 'is-fatal is-reveal-flip')}
        `;
      }

      let explainText = '';
      if (v.fatalDrawnCard && lastStep && !lastStep.success) {
        const guessWord = lastStep.choice === 'HIGHER' ? '更大' : (lastStep.choice === 'LOWER' ? '更小' : '撞柱');
        if (lastStep.hitPost) {
          explainText = `${escapeHtml(lastStep.nickname)} 猜「${guessWord}」，翻出同点数 ${escapeHtml(lastStep.toCard)}（撞柱）`;
        } else if (lastStep.choice === 'EQUAL') {
          explainText = `${escapeHtml(lastStep.nickname)} 搏撞柱，实际翻出 ${escapeHtml(lastStep.toCard)}（与 ${escapeHtml(lastStep.fromCard)} 点数不同）`;
        } else {
          const actualWord = lastStep.toRank > lastStep.fromRank ? '更大' : '更小';
          explainText = `${escapeHtml(lastStep.nickname)} 猜「${guessWord}」，实际 ${escapeHtml(lastStep.toCard)} 比 ${escapeHtml(lastStep.fromCard)} ${actualWord}`;
        }
      } else if (!v.fatalDrawnCard) {
        explainText = `${escapeHtml(v.currentTurnNickname || '')} 出牌超时，包圆酒池`;
      }

      const explainHtml = explainText
        ? `<div class="hl-result-explain">${explainText}</div>`
        : '';

      canvas.innerHTML = `
        <div class="hl-header-row">
          <span class="pot-pill">酒池爆了 · ${v.potUnits} 杯</span>
          <span class="caption-muted">连对 ${v.streak} 手</span>
        </div>
        ${scaleHtml}
        <div class="poker-stage">
          ${renderPokerCard(v.currentCard)}
          ${compareHtml}
        </div>
        ${explainHtml}
        ${steps.length > 1 ? renderTrailHtml(steps) : ''}
      `;
      return;
    }

    let actionHtml = '';
    const minR = v.minRank || 1;
    const maxR = v.maxRank || 13;
    const curRank = v.currentCard ? v.currentCard.rank : 7;
    const canHigher = curRank < maxR;
    const canLower = curRank > minR;

    if (snap.viewerRole === 'DISPLAY' || !v.isMyTurn) {
      const turnPlayerObj = (players || []).find((p) => p.playerId === v.currentTurnPlayerId);
      const turnAway = turnPlayerObj && playerPresenceOf(turnPlayerObj) !== 'ONLINE';
      const awayHint = turnAway ? `<span class="presence-tag away" style="margin-left:4px;">暂离 · 超时自动跳过</span>` : '';
      actionHtml = `
        <div style="font-size:17px;font-weight:600;margin-top:6px;">
          等待 <span style="color:var(--ios-blue);">${escapeHtml(v.currentTurnNickname)}</span>${awayHint} 猜大小
          <span id="hl-cd" class="caption-muted"></span>
        </div>
      `;
    } else {
      const highSub = !canHigher
        ? '已是最大牌'
        : (curRank === maxR - 1 ? '仅 K' : `${HL_RANKS[curRank]} ~ K`);
      const lowSub = !canLower
        ? '已是最小牌'
        : (curRank === minR + 1 ? '仅 A' : `A ~ ${HL_RANKS[curRank - 2]}`);
      const passBtnHtml = v.canPassTurn
        ? `<button id="btn-hl-pass" class="ios-btn ios-btn-filled" type="button" style="grid-column:span 2;background:var(--ios-green);">见好就收 · 甩给下家</button>`
        : '';
      actionHtml = `
        <p class="caption-muted" style="margin-bottom:10px;">轮到你猜下一张牌 <span id="hl-cd"></span></p>
        <div class="hl-actions-grid">
          <button id="btn-hl-high" class="ios-btn ios-btn-filled hl-choice-btn" type="button" ${canHigher ? '' : 'disabled'}>
            <span class="hl-btn-main">猜更大</span>
            <span class="hl-btn-sub">${highSub}</span>
          </button>
          <button id="btn-hl-low" class="ios-btn ios-btn-tinted hl-choice-btn" type="button" ${canLower ? '' : 'disabled'}>
            <span class="hl-btn-main">猜更小</span>
            <span class="hl-btn-sub">${lowSub}</span>
          </button>
          <button id="btn-hl-equal" class="ios-btn ios-btn-gray" type="button" style="grid-column:span 2;height:42px;font-size:14px;">搏同点数撞柱（中了+1.5杯直接甩锅）</button>
          ${passBtnHtml}
        </div>
      `;
    }

    canvas.innerHTML = `
      <div class="hl-header-row">
        <span class="pot-pill">当前酒池 ${v.potUnits} 杯</span>
        <span class="caption-muted">连对 ${v.streak} 手 · 剩 ${v.remainingDeckCount} 张</span>
      </div>
      ${scaleHtml}
      <div class="poker-stage">
        ${renderPokerCard(v.currentCard)}
      </div>
      ${actionHtml}
      ${renderTrailHtml(steps)}
    `;

    bindCountdown('hl-cd', v.turnDeadlineMs);

    if (v.isMyTurn && snap.viewerRole === 'PLAYER') {
      const highBtn = document.getElementById('btn-hl-high');
      const lowBtn = document.getElementById('btn-hl-low');
      if (highBtn && canHigher) {
        highBtn.onclick = () => {
          Sound.tap();
          sendWs('GAME_ACTION', { actionType: 'GUESS', choice: 'HIGHER' });
        };
      }
      if (lowBtn && canLower) {
        lowBtn.onclick = () => {
          Sound.tap();
          sendWs('GAME_ACTION', { actionType: 'GUESS', choice: 'LOWER' });
        };
      }
      document.getElementById('btn-hl-equal').onclick = () => {
        Sound.tap();
        sendWs('GAME_ACTION', { actionType: 'GUESS', choice: 'EQUAL' });
      };
      const passBtn = document.getElementById('btn-hl-pass');
      if (passBtn) {
        passBtn.onclick = () => {
          Sound.tap();
          sendWs('GAME_ACTION', { actionType: 'PASS_TURN' });
        };
      }
    }
  }

  // --- 游戏 G：红蓝分队默契考验 ---
  function renderTeamSync(canvas, snap) {
    const v = snap.gameView;
    if (!v) return;

    const isFinished = v.phase === 'FINISHED' && v.reveal;
    const redTraitors = new Set((v.reveal && v.reveal.redTraitorIds) || []);
    const blueTraitors = new Set((v.reveal && v.reveal.blueTraitorIds) || []);

    const renderMemberTags = (list, traitors) => (list || []).map((m) => {
      const isTraitor = isFinished && traitors.has(m.playerId);
      const choiceTxt = isFinished && m.revealedChoice
        ? `(${m.revealedChoice === 'TIMEOUT' ? '超时' : (m.revealedChoice === 'A' ? v.optionA : v.optionB)})`
        : '';
      return `<span class="team-member-tag ${isTraitor ? 'traitor' : ''}">${escapeHtml(m.nickname)}${escapeHtml(choiceTxt)}</span>`;
    }).join('');

    const redPercent = isFinished ? `${v.reveal.redSyncPercent}%` : `${(v.redTeam || []).length}人`;
    const bluePercent = isFinished ? `${v.reveal.blueSyncPercent}%` : `${(v.blueTeam || []).length}人`;

    const teamsBarHtml = `
      <div class="teams-vs-bar">
        <div class="team-box red ${v.myTeam === 'RED' ? 'is-mine' : ''}">
          <div class="team-box-head"><span>红队 ${v.myTeam === 'RED' ? '(你)' : ''}</span><span>${redPercent}</span></div>
          <div class="team-members-wrap">${renderMemberTags(v.redTeam, redTraitors)}</div>
        </div>
        <div class="team-box blue ${v.myTeam === 'BLUE' ? 'is-mine' : ''}">
          <div class="team-box-head"><span>蓝队 ${v.myTeam === 'BLUE' ? '(你)' : ''}</span><span>${bluePercent}</span></div>
          <div class="team-members-wrap">${renderMemberTags(v.blueTeam, blueTraitors)}</div>
        </div>
      </div>
    `;

    if (isFinished) {
      canvas.innerHTML = `
        ${teamsBarHtml}
        <div class="bomb-topic-title" style="font-size:20px;margin:8px 0 6px;">${escapeHtml(v.topic)}</div>
        <p class="caption-muted">红队 ${v.reveal.redCountA}:${v.reveal.redCountB} · 蓝队 ${v.reveal.blueCountA}:${v.reveal.blueCountB}</p>
      `;
      return;
    }

    const doneCount = (v.submittedPlayerIds || []).length;
    const totalCount = (v.redTeam || []).length + (v.blueTeam || []).length;

    if (snap.viewerRole === 'DISPLAY' || snap.selfSpectating) {
      canvas.innerHTML = `
        ${teamsBarHtml}
        <div class="bomb-topic-title" style="font-size:${snap.viewerRole === 'DISPLAY' ? '26px' : '20px'};margin:14px 0;">${escapeHtml(v.topic)}</div>
        <div class="dilemma-grid">
          <div class="dilemma-btn" style="display:flex;align-items:center;justify-content:center;cursor:default;">${escapeHtml(v.optionA)}</div>
          <div class="dilemma-btn" style="display:flex;align-items:center;justify-content:center;cursor:default;">${escapeHtml(v.optionB)}</div>
        </div>
        <p class="caption-muted" style="margin-top:14px;">已锁定 ${doneCount} / ${totalCount} · <span id="ts-cd"></span></p>
      `;
      bindCountdown('ts-cd', v.deadlineMs);
      return;
    }

    const sig = `teamsync-${snap.roundNumber}-${v.topic || ''}-${v.optionA || ''}-${v.myChoice || 'none'}`;
    if (App.stageDomSig === sig && document.getElementById('ts-progress')) {
      document.getElementById('ts-progress').textContent = `已锁定 ${doneCount}/${totalCount}`;
      bindCountdown('ts-cd', v.deadlineMs);
      return;
    }
    App.stageDomSig = sig;

    canvas.innerHTML = `
      ${teamsBarHtml}
      <div class="caption-muted"><span id="ts-progress">已锁定 ${doneCount}/${totalCount}</span> · <span id="ts-cd"></span></div>
      <div class="bomb-topic-title" style="font-size:20px;margin:10px 0 16px;">${escapeHtml(v.topic)}</div>
      <div class="dilemma-grid">
        <button id="btn-ts-a" type="button" class="dilemma-btn ${v.myChoice === 'A' ? 'is-picked' : ''}" ${v.myChoice ? 'disabled' : ''}>
          ${escapeHtml(v.optionA)}
        </button>
        <button id="btn-ts-b" type="button" class="dilemma-btn ${v.myChoice === 'B' ? 'is-picked' : ''}" ${v.myChoice ? 'disabled' : ''}>
          ${escapeHtml(v.optionB)}
        </button>
      </div>
    `;
    bindCountdown('ts-cd', v.deadlineMs);

    if (!v.myChoice) {
      document.getElementById('btn-ts-a').onclick = () => {
        Sound.tap();
        sendWs('GAME_ACTION', { actionType: 'CHOOSE_OPTION', choice: 'A' });
      };
      document.getElementById('btn-ts-b').onclick = () => {
        Sound.tap();
        sendWs('GAME_ACTION', { actionType: 'CHOOSE_OPTION', choice: 'B' });
      };
    }
  }

  // --- 游戏 E：真假变绿抢按 ---
  function renderReactionLight(canvas, snap) {
    const v = snap.gameView;
    if (!v) return;

    if (v.signal === 'FINISHED') {
      App.stageDomSig = 'react-end-' + snap.roundNumber;
      const rows = v.rankings || [];
      // 与服务端结算对齐：只有"没有任何超时玩家且至少 2 人正常完赛"时，最慢的 OK 玩家才受罚；
      // 有 TIMEOUT 玩家时罚的是超时者本人，正常完赛的玩家不该被误标红
      const okRows = rows.filter((x) => x.status === 'OK');
      const worstOkMs = okRows.length ? Math.max(...okRows.map((x) => x.reactionMs || 0)) : null;
      const hasTimeout = rows.some((x) => x.status === 'TIMEOUT');
      canvas.innerHTML = `
        <div class="ios-inset-list">
          ${rows.map((r) => {
            const isBad = r.status === 'FALSE_START' || r.status === 'TIMEOUT'
              || (!hasTimeout && okRows.length >= 2 && r.status === 'OK' && r.reactionMs === worstOkMs);
            const label = r.status === 'FALSE_START'
              ? '抢跑受罚'
              : (r.status === 'TIMEOUT' ? '超时未按' : `${r.reactionMs} ms`);
            return `<div class="ios-list-row ${isBad ? 'is-loser' : ''}">
              <span>${escapeHtml(r.nickname)}</span>
              <span>${label}</span>
            </div>`;
          }).join('')}
        </div>
      `;
      return;
    }

    if (v.signal === 'GREEN_GO' && App.lastReactionSignal !== 'GREEN_GO') {
      App.greenShownPerf = performance.now();
      Sound.settle();
      triggerHapticFlash([60], false);
    } else if (v.signal === 'AMBER_FAKE' && App.lastReactionSignal !== 'AMBER_FAKE') {
      Sound.tick(true);
    }
    App.lastReactionSignal = v.signal;

    const doneCount = (v.tappedPlayerIds || []).length + (v.falseStartedPlayerIds || []).length;

    if (snap.viewerRole === 'DISPLAY' || snap.selfSpectating) {
      const cls = v.signal === 'GREEN_GO' ? 'go' : (v.signal === 'AMBER_FAKE' ? 'fake' : 'wait');
      const title = v.signal === 'GREEN_GO' ? '绿灯！立即抢按！' : (v.signal === 'AMBER_FAKE' ? '假动作！别按！' : '屏住呼吸...');
      canvas.innerHTML = `
        <div class="reaction-pad ${cls}" style="cursor:default;">
          <div class="reaction-headline">${title}</div>
          <div class="reaction-sub">已响应 ${doneCount} / ${v.totalPlayers}</div>
        </div>
      `;
      return;
    }

    if (v.myStatus === 'FALSE_START') {
      canvas.innerHTML = `
        <div class="reaction-pad locked">
          <div class="reaction-headline" style="color:var(--ios-red);">你抢跑了</div>
          <div class="reaction-sub">变绿前误触已锁定受罚，等待其余人完成</div>
        </div>
      `;
      return;
    }

    if (v.myStatus === 'TAPPED') {
      canvas.innerHTML = `
        <div class="reaction-pad locked">
          <div class="reaction-headline" style="color:var(--ios-green);">${v.myReactionMs} ms</div>
          <div class="reaction-sub">已锁定手速（${doneCount} / ${v.totalPlayers}）</div>
        </div>
      `;
      return;
    }

    const padClass = v.signal === 'GREEN_GO' ? 'go' : (v.signal === 'AMBER_FAKE' ? 'fake' : 'wait');
    const padTitle = v.signal === 'GREEN_GO'
      ? '立即点击！'
      : (v.signal === 'AMBER_FAKE' ? '假动作！稳住别按！' : '稳住，等变绿再按');
    const padSub = v.signal === 'GREEN_GO' ? '拼手速！最慢的人喝酒' : '现在点击将判定为抢跑';

    canvas.innerHTML = `
      <button id="btn-reaction-pad" type="button" class="reaction-pad ${padClass}">
        <div class="reaction-headline">${padTitle}</div>
        <div class="reaction-sub">${padSub}</div>
      </button>
    `;

    document.getElementById('btn-reaction-pad').onpointerdown = (e) => {
      e.preventDefault();
      Sound.unlock();
      Sound.tap();
      const payload = { actionType: 'TAP' };
      if (v.signal === 'GREEN_GO' && App.greenShownPerf !== null) {
        payload.reactionMs = Math.max(50, Math.round(performance.now() - App.greenShownPerf));
      }
      sendWs('GAME_ACTION', payload);
    };
  }

  // --- 游戏 A：盲测 7.77 秒 ---
  function renderBlind777(canvas, snap) {
    const v = snap.gameView;
    if (!v) return;

    if (v.phase === 'FINISHED') {
      cancelAnimationFrame(App.blindAnimFrame);
      App.stageDomSig = 'blind-finished-' + snap.roundNumber;
      const rows = v.rankings || [];
      // 按偏差值标红所有垫底者（服务端罚的就是 diff==worst 的全部人），全员并列时不误伤任何人
      const diffs = rows.map((r) => r.diffMs || 0);
      const worstDiff = diffs.length ? Math.max(...diffs) : 0;
      const bestDiff = diffs.length ? Math.min(...diffs) : 0;
      const allTimedOut = rows.length > 0 && rows.every((r) => r.timedOut);
      canvas.innerHTML = `
        <div class="ios-inset-list">
          ${rows.map((r, idx) => {
            const isWorst = rows.length > 1
              && (allTimedOut || (r.diffMs === worstDiff && worstDiff !== bestDiff));
            const val = r.timedOut
              ? '超时未松手'
              : `${(r.elapsedMs / 1000).toFixed(2)}s（差 ${(r.diffMs / 1000).toFixed(2)}s）`;
            return `<div class="ios-list-row ${isWorst ? 'is-loser' : ''}">
              <span>${idx + 1}. ${escapeHtml(r.nickname)}</span>
              <span>${val}</span>
            </div>`;
          }).join('')}
        </div>
      `;
      return;
    }

    const doneCount = (v.submittedPlayerIds || []).length;
    if (snap.viewerRole === 'DISPLAY' || snap.selfSpectating) {
      canvas.innerHTML = `
        <div class="watch-dial">
          <svg viewBox="0 0 220 220">
            <circle class="dial-track" cx="110" cy="110" r="98"/>
            <circle class="dial-progress" cx="110" cy="110" r="98" stroke-dasharray="615.75" stroke-dashoffset="150"/>
          </svg>
          <div class="dial-digits">7.77</div>
          <div class="dial-sub">目标秒数</div>
        </div>
        <p class="caption-muted">已锁定成绩 ${doneCount} / ${v.totalPlayers}</p>
      `;
      return;
    }

    if (v.hasSubmitted) {
      App.stageDomSig = 'blind-locked-' + snap.roundNumber;
      canvas.innerHTML = `
        <div class="watch-dial">
          <svg viewBox="0 0 220 220">
            <circle class="dial-track" cx="110" cy="110" r="98"/>
            <circle class="dial-progress" cx="110" cy="110" r="98" stroke-dasharray="615.75" stroke-dashoffset="0" style="stroke:var(--ios-green);"/>
          </svg>
          <div class="dial-digits" style="font-size:32px;">已锁定</div>
          <div class="dial-sub">等待其他人松手</div>
        </div>
        <p class="caption-muted">已完成 ${doneCount} / ${v.totalPlayers}</p>
      `;
      return;
    }

    const sig = `blind-play-${snap.roundNumber}`;
    if (App.stageDomSig === sig && document.getElementById('blind-hold-btn')) {
      const cap = document.getElementById('blind-done-cap');
      if (cap) cap.textContent = `已完成 ${doneCount} / ${v.totalPlayers}`;
      return;
    }
    App.stageDomSig = sig;

    const CIRC = 615.75;
    canvas.innerHTML = `
      <div id="blind-dial" class="watch-dial">
        <svg viewBox="0 0 220 220">
          <circle class="dial-track" cx="110" cy="110" r="98"/>
          <circle id="blind-arc" class="dial-progress" cx="110" cy="110" r="98"
                  stroke-dasharray="${CIRC}" stroke-dashoffset="${CIRC}"/>
        </svg>
        <div id="blind-digits" class="dial-digits">0.00</div>
        <div id="blind-hint" class="dial-sub">目标 7.77 秒</div>
      </div>
      <button id="blind-hold-btn" class="ios-hold-trigger" type="button">按住开始读秒</button>
      <p id="blind-done-cap" class="caption-muted" style="margin-top:16px;">已完成 ${doneCount} / ${v.totalPlayers}</p>
    `;

    const btn = document.getElementById('blind-hold-btn');
    const dial = document.getElementById('blind-dial');
    const arc = document.getElementById('blind-arc');
    const digits = document.getElementById('blind-digits');
    const hint = document.getElementById('blind-hint');

    const onDown = (e) => {
      e.preventDefault();
      Sound.unlock();
      if (App.blindHoldStartPerf !== null) return;
      if (e.pointerId != null && btn.setPointerCapture) {
        try { btn.setPointerCapture(e.pointerId); } catch (_) {}
      }
      App.blindHoldStartPerf = performance.now();
      btn.classList.add('is-holding');
      btn.textContent = '到 7.77 秒松手';
      Sound.tap();

      const frame = () => {
        if (App.blindHoldStartPerf === null) return;
        const ms = performance.now() - App.blindHoldStartPerf;
        if (ms < 2000) {
          digits.textContent = (ms / 1000).toFixed(2);
          const ratio = Math.min(1, ms / 7770);
          arc.style.strokeDashoffset = String(CIRC * (1 - ratio));
        } else {
          dial.classList.add('is-blind');
          digits.textContent = '••.••';
          hint.textContent = '盲猜进行中，凭感觉松手';
          arc.style.strokeDashoffset = String(CIRC * 0.35);
        }
        App.blindAnimFrame = requestAnimationFrame(frame);
      };
      App.blindAnimFrame = requestAnimationFrame(frame);
    };

    const onUp = (e) => {
      if (e) e.preventDefault();
      if (App.blindHoldStartPerf === null) return;
      const elapsed = Math.round(performance.now() - App.blindHoldStartPerf);
      App.blindHoldStartPerf = null;
      cancelAnimationFrame(App.blindAnimFrame);
      btn.classList.remove('is-holding');
      dial.classList.remove('is-blind');

      if (elapsed < 120) {
        digits.textContent = '0.00';
        hint.textContent = '按得太短，请按住不放';
        btn.textContent = '按住开始读秒';
        arc.style.strokeDashoffset = String(CIRC);
        return;
      }
      Sound.settle();
      sendWs('GAME_ACTION', { actionType: 'SUBMIT_TIME', elapsedMs: elapsed });
    };

    btn.addEventListener('pointerdown', onDown);
    btn.addEventListener('pointerup', onUp);
    btn.addEventListener('pointercancel', onUp);
    btn.addEventListener('contextmenu', (e) => e.preventDefault());
  }

  // --- 游戏 B：贪心倒酒杯 ---
  function renderGreedyCup(canvas, snap, players) {
    const v = snap.gameView;
    if (!v) return;

    // 自己正按住倒酒时，本地 rAF 动画接管渲染：必须先判断再取消，
    // 否则 START_POUR 的回包快照会在这里杀掉刚启动的倒酒动画，画面卡死
    if (v.isMyTurn && App.cupHoldStartPerf !== null && document.getElementById('btn-hold-pour')) {
      return;
    }
    cancelAnimationFrame(App.cupAnimFrame);

    const isOverflowed = v.phase === 'OVERFLOWED';
    const baseLevel = v.currentLevel || 0;
    const fillPct = Math.min(100, baseLevel);

    if (isOverflowed) {
      App.cupHoldStartPerf = null;
      App.stageDomSig = 'cup-over-' + snap.roundNumber;
      const historyRows = (v.history || []).slice(-5).reverse();
      canvas.innerHTML = `
        <div class="tumbler-scene">
          <div class="tumbler-readout" style="color:var(--ios-red);">${baseLevel}</div>
          <div class="tumbler-glass">
            <div class="tumbler-liquid is-overflowed" style="height:${fillPct}%"></div>
            <div class="tumbler-danger-mark"><span>55+</span></div>
          </div>
        </div>
        <p class="caption-muted" style="margin-bottom:14px;">本局隐藏溢出线：<strong>${v.revealedThreshold != null ? v.revealedThreshold : '-'}</strong></p>
        <div class="ios-inset-list">
          ${historyRows.map((h) => `
            <div class="ios-list-row ${h.playerId === v.loserPlayerId ? 'is-loser' : ''}">
              <span>${escapeHtml(h.nickname)}</span>
              <span>+${h.addedUnits} → ${h.afterLevel}</span>
            </div>
          `).join('')}
        </div>
      `;
      return;
    }

    App.stageDomSig = `cup-turn-${snap.roundNumber}-${v.currentTurnPlayerId}-${v.pouring}`;
    const lastPour = (v.history && v.history.length) ? v.history[v.history.length - 1] : null;
    const subText = lastPour
      ? `上一手：${lastPour.nickname} 注入 +${lastPour.addedUnits}`
      : '越过 55 虚线后，每一滴都可能溢出';

    let actionArea = '';
    if (snap.viewerRole === 'DISPLAY' || !v.isMyTurn) {
      const turnPlayerObj = (players || []).find((p) => p.playerId === v.currentTurnPlayerId);
      const turnAway = turnPlayerObj && playerPresenceOf(turnPlayerObj) !== 'ONLINE';
      const awayHint = turnAway ? `<span class="presence-tag away" style="margin-left:4px;">暂离 · 超时自动跳过</span>` : '';
      const stateTxt = v.pouring ? '正在往杯里倒酒...' : '准备倒酒';
      actionArea = `
        <div style="font-size:17px;font-weight:600;margin-top:4px;">
          ${escapeHtml(v.currentTurnNickname)}${awayHint} ${stateTxt}
          <span id="cup-cd" class="caption-muted"></span>
        </div>
      `;
    } else {
      actionArea = `
        <button id="btn-hold-pour" class="ios-pour-btn" type="button">按住注酒，松手传下家</button>
        <p class="caption-muted" style="margin-top:12px;">当前轮到你 <span id="cup-cd"></span></p>
      `;
    }

    canvas.innerHTML = `
      <div class="tumbler-scene">
        <div id="cup-live-num" class="tumbler-readout">${baseLevel}</div>
        <div class="tumbler-glass">
          <div id="cup-live-fill" class="tumbler-liquid" style="height:${fillPct}%"></div>
          <div class="tumbler-danger-mark"><span>55+</span></div>
        </div>
      </div>
      <p class="caption-muted" style="margin-bottom:18px;">${escapeHtml(subText)}</p>
      ${actionArea}
    `;

    bindCountdown('cup-cd', v.turnDeadlineMs);

    if (!v.isMyTurn && v.pouring) {
      const rate = v.pourRatePerSec || 18;
      const animStart = performance.now();
      const numEl = document.getElementById('cup-live-num');
      const fillEl = document.getElementById('cup-live-fill');
      const tickAnim = () => {
        if (!document.getElementById('cup-live-fill')) return;
        const est = Math.min(100, baseLevel + Math.round(((performance.now() - animStart) / 1000) * rate));
        if (numEl) numEl.textContent = String(est);
        if (fillEl) fillEl.style.height = `${est}%`;
        App.cupAnimFrame = requestAnimationFrame(tickAnim);
      };
      App.cupAnimFrame = requestAnimationFrame(tickAnim);
    }

    if (v.isMyTurn && snap.viewerRole === 'PLAYER') {
      const btn = document.getElementById('btn-hold-pour');
      const numEl = document.getElementById('cup-live-num');
      const fillEl = document.getElementById('cup-live-fill');
      const rate = v.pourRatePerSec || 18;
      let lastTickBucket = 0;

      const onDown = (e) => {
        e.preventDefault();
        Sound.unlock();
        if (App.cupHoldStartPerf !== null) return;
        if (e.pointerId != null && btn.setPointerCapture) {
          try { btn.setPointerCapture(e.pointerId); } catch (_) {}
        }
        App.cupHoldStartPerf = performance.now();
        lastTickBucket = 0;
        btn.classList.add('is-pouring');
        btn.textContent = '松手即停';
        sendWs('GAME_ACTION', { actionType: 'START_POUR' });

        const step = () => {
          if (App.cupHoldStartPerf === null) return;
          const heldMs = performance.now() - App.cupHoldStartPerf;
          const added = Math.max(3, Math.round((heldMs / 1000) * rate));
          const cur = baseLevel + added;
          if (numEl) numEl.textContent = String(cur);
          if (fillEl) fillEl.style.height = `${Math.min(100, cur)}%`;
          if (Math.floor(heldMs / 200) > lastTickBucket) {
            lastTickBucket = Math.floor(heldMs / 200);
            Sound.tick(cur >= 55);
          }
          App.cupAnimFrame = requestAnimationFrame(step);
        };
        App.cupAnimFrame = requestAnimationFrame(step);
      };

      const onUp = (e) => {
        if (e) e.preventDefault();
        if (App.cupHoldStartPerf === null) return;
        const heldMs = Math.max(60, Math.round(performance.now() - App.cupHoldStartPerf));
        App.cupHoldStartPerf = null;
        cancelAnimationFrame(App.cupAnimFrame);
        btn.classList.remove('is-pouring');
        btn.disabled = true;
        btn.textContent = '已传给下家';
        Sound.tap();
        sendWs('GAME_ACTION', { actionType: 'STOP_POUR', holdMs: heldMs });
      };

      btn.addEventListener('pointerdown', onDown);
      btn.addEventListener('pointerup', onUp);
      btn.addEventListener('pointercancel', onUp);
      btn.addEventListener('contextmenu', (e) => e.preventDefault());
    }
  }

  // --- 游戏 C：夺命定时炸弹 ---
  function startBombHeartbeat(tempoLevel, isHolder) {
    stopBombHeartbeat();
    const interval = tempoLevel >= 3 ? 280 : (tempoLevel === 2 ? 480 : 760);
    App.bombTickTimer = setInterval(() => {
      Sound.tick(tempoLevel >= 3);
      if (isHolder && canVibrateNow()) {
        try { navigator.vibrate(tempoLevel >= 3 ? 80 : 40); } catch (_) {}
      }
    }, interval);
  }

  function stopBombHeartbeat() {
    if (App.bombTickTimer) {
      clearInterval(App.bombTickTimer);
      App.bombTickTimer = null;
    }
  }

  function renderBombPass(canvas, snap, players) {
    const v = snap.gameView;
    if (!v) return;

    if (v.phase !== 'TICKING') {
      stopBombHeartbeat();
      document.body.classList.remove('bomb-danger-mode');
      App.stageDomSig = 'bomb-end-' + snap.roundNumber;
      canvas.innerHTML = `
        <div class="radar-stage">
          <div class="radar-core" style="background:var(--ios-red);color:#fff;">终</div>
        </div>
        <h3 style="font-size:24px;margin:0 0 8px;color:var(--ios-red);">在 ${escapeHtml(v.victimNickname || '')} 手中引爆</h3>
        <p class="caption-muted">共传递 ${v.passCount} 次 · 题目：${escapeHtml(v.topic)}</p>
      `;
      return;
    }

    const holding = !!v.isHoldingBomb && snap.viewerRole === 'PLAYER';
    document.body.classList.toggle('bomb-danger-mode', holding);
    startBombHeartbeat(v.tempoLevel || 1, holding);

    const holderObj = (players || []).find((p) => p.playerId === v.holderPlayerId);
    const holderAway = !!(holderObj && playerPresenceOf(holderObj) !== 'ONLINE');
    const sig = `bomb-${snap.roundNumber}-${v.topic || ''}-${v.holderPlayerId}-${holding}-${holderAway}`;
    if (App.stageDomSig === sig) {
      const cnt = document.getElementById('bomb-pass-count');
      if (cnt) cnt.textContent = `已传递 ${v.passCount} 次`;
      return;
    }
    App.stageDomSig = sig;

    if (holding) {
      triggerHapticFlash([100, 50, 100], false);
      canvas.innerHTML = `
        <div class="radar-stage">
          <div class="radar-ring"></div>
          <div class="radar-ring r2"></div>
          <div class="radar-core">${escapeHtml(initialOf(v.holderNickname))}</div>
        </div>
        <div style="font-size:13px;opacity:0.85;font-weight:600;">说出答案后立即传出</div>
        <div class="bomb-topic-title">${escapeHtml(v.topic)}</div>
        <button id="btn-pass-bomb" class="ios-bomb-white-btn" type="button">答完传给下家</button>
        <p id="bomb-pass-count" style="font-size:13px;opacity:0.8;margin:16px 0 0;">已传递 ${v.passCount} 次</p>
      `;
      const passBtn = document.getElementById('btn-pass-bomb');
      const waitMs = Math.max(0, (v.canPassAfterMs || 0) - serverNow());
      if (waitMs > 0) {
        passBtn.disabled = true;
        setTimeout(() => { if (passBtn) passBtn.disabled = false; }, waitMs);
      }
      passBtn.onclick = () => {
        Sound.unlock();
        Sound.tap();
        sendWs('GAME_ACTION', { actionType: 'PASS_BOMB' });
      };
    } else {
      const color = avatarColorFor(holderObj ? holderObj.seatNumber : 1);
      const awayHint = holderAway ? ` <span class="presence-tag away">暂离 · 超时自动传出</span>` : '';
      canvas.innerHTML = `
        <div class="radar-stage">
          <div class="radar-ring"></div>
          <div class="radar-ring r2"></div>
          <div class="radar-core" style="background:${color};color:#fff;">${escapeHtml(initialOf(v.holderNickname))}</div>
        </div>
        <div class="caption-muted">本局题目</div>
        <div class="bomb-topic-title">${escapeHtml(v.topic)}</div>
        <div style="font-size:18px;font-weight:600;margin-bottom:6px;">
          当前在 <span style="color:var(--ios-red);">${escapeHtml(v.holderNickname)}</span>${awayHint} 手中
        </div>
        <p id="bomb-pass-count" class="caption-muted">已传递 ${v.passCount} 次</p>
      `;
    }
  }

  // --- 游戏 D：缺德盲投 ---
  function renderShadyVote(canvas, snap, players) {
    const v = snap.gameView;
    if (!v) return;

    const seatMap = {};
    (players || []).forEach((p) => { seatMap[p.playerId] = p.seatNumber; });

    if (v.phase === 'FINISHED') {
      App.stageDomSig = 'vote-end-' + snap.roundNumber;
      const losers = new Set(v.loserPlayerIds || []);
      const tallies = v.tallies || [];
      const totalVotes = Math.max(1, tallies.reduce((acc, t) => acc + (t.votes || 0), 0));

      canvas.innerHTML = `
        <span class="ios-badge" style="margin-bottom:10px;">${escapeHtml(v.modeTitle)}</span>
        <div class="bomb-topic-title" style="font-size:20px;margin-bottom:18px;">${escapeHtml(v.question)}</div>
        <div class="ios-inset-list">
          ${tallies.map((t, idx) => `
            <div class="ios-list-row ${losers.has(t.playerId) ? 'is-loser' : ''}">
              <div class="row-bar-fill" data-pct="${Math.round((t.votes / totalVotes) * 100)}"></div>
              <span style="display:inline-flex;align-items:center;gap:8px;">
                <span class="avatar-circle" style="width:24px;height:24px;font-size:11px;background:${avatarColorFor(seatMap[t.playerId] || (idx + 1))};">
                  ${escapeHtml(initialOf(t.nickname))}
                </span>
                <span>${escapeHtml(t.nickname)}</span>
              </span>
              <span>${t.votes} 票</span>
            </div>
          `).join('')}
        </div>
      `;

      setTimeout(() => {
        requestAnimationFrame(() => {
          canvas.querySelectorAll('.row-bar-fill').forEach((bar) => {
            bar.style.width = bar.getAttribute('data-pct') + '%';
          });
        });
      }, 150);
      return;
    }

    const votedCount = (v.votedPlayerIds || []).length;
    const totalCount = v.requiredVoters || (snap.viewerRole === 'DISPLAY' ? v.totalPlayers : (v.candidates || []).length);

    if (snap.viewerRole === 'DISPLAY' || snap.selfSpectating) {
      canvas.innerHTML = `
        <span class="ios-badge">${escapeHtml(v.modeTitle)}</span>
        <div class="bomb-topic-title" style="font-size:${snap.viewerRole === 'DISPLAY' ? '30px' : '22px'};margin:18px 0;">${escapeHtml(v.question)}</div>
        <p class="caption-muted" style="font-size:16px;">已匿名投票 ${votedCount} / ${totalCount} · <span id="vote-cd"></span></p>
      `;
      bindCountdown('vote-cd', v.deadlineMs);
      return;
    }

    // 签名必须包含题目与候选人列表：房主换题或有人中途离场时强制重建 DOM
    const sig = `vote-play-${snap.roundNumber}-${v.question || ''}-${v.myVotedTargetId || 'none'}-${(v.candidates || []).map((c) => c.playerId).join('.')}`;
    if (App.stageDomSig === sig && document.getElementById('vote-progress-text')) {
      document.getElementById('vote-progress-text').textContent = `已投 ${votedCount}/${totalCount}`;
      bindCountdown('vote-cd', v.deadlineMs);
      return;
    }
    App.stageDomSig = sig;

    canvas.innerHTML = `
      <div style="display:flex;align-items:center;gap:8px;margin-bottom:6px;">
        <span class="ios-badge">${escapeHtml(v.modeTitle)}</span>
        <span class="caption-muted"><span id="vote-progress-text">已投 ${votedCount}/${totalCount}</span> · <span id="vote-cd"></span></span>
      </div>
      <div class="bomb-topic-title" style="font-size:21px;margin-bottom:18px;">${escapeHtml(v.question)}</div>
      <div class="ios-vote-grid">
        ${(v.candidates || []).map((c, idx) => {
          const picked = v.myVotedTargetId === c.playerId;
          const color = avatarColorFor(seatMap[c.playerId] || (idx + 1));
          return `<button type="button" class="ios-vote-card ${picked ? 'is-selected' : ''}"
                          data-target="${escapeHtml(c.playerId)}" ${v.myVotedTargetId ? 'disabled' : ''}>
            <span class="avatar-circle" style="background:${color};">${escapeHtml(initialOf(c.nickname))}</span>
            <span style="flex:1;overflow:hidden;text-overflow:ellipsis;white-space:nowrap;">${escapeHtml(c.nickname)}</span>
          </button>`;
        }).join('')}
      </div>
    `;
    bindCountdown('vote-cd', v.deadlineMs);

    if (!v.myVotedTargetId) {
      canvas.querySelectorAll('.ios-vote-card').forEach((btn) => {
        btn.onclick = () => {
          Sound.tap();
          sendWs('GAME_ACTION', {
            actionType: 'CAST_VOTE',
            targetPlayerId: btn.getAttribute('data-target')
          });
        };
      });
    }
  }

  // --- 游戏 H：撞号翻车 ---
  function renderNumberClash(canvas, snap, players) {
    const v = snap.gameView;
    if (!v) return;

    const seatMap = {};
    (players || []).forEach((p) => { seatMap[p.playerId] = p.seatNumber; });

    if (v.phase === 'FINISHED') {
      App.stageDomSig = 'nc-end-' + snap.roundNumber;
      const groups = (v.groups || []).filter((g) => (g.players || []).length > 0);
      const badgeText = v.noClashRound ? '全员零撞号 · 最怂独饮' : '亮牌揭晓';
      canvas.innerHTML = `
        <span class="ios-badge" style="margin-bottom:12px;">${badgeText}</span>
        <div class="nc-reveal-list">
          ${groups.map((g, idx) => {
            const stateCls = g.clashed ? 'is-clashed' : (g.coward ? 'is-coward' : 'is-safe');
            const tagText = g.clashed ? '撞号翻车' : (g.coward ? '最小最怂' : '安全');
            const chipsHtml = (g.players || []).map((p) => `
              <span class="nc-player-pill">
                <span class="avatar-circle" style="width:20px;height:20px;font-size:10px;background:${avatarColorFor(seatMap[p.playerId] || 1)};">${escapeHtml(initialOf(p.nickname))}</span>
                <span>${escapeHtml(p.nickname)}</span>
              </span>
            `).join('');
            return `
              <div class="nc-reveal-row ${stateCls}" style="animation-delay:${Math.min(idx * 70, 280)}ms;">
                <div class="nc-num-badge">${g.number}</div>
                <div class="nc-players-wrap">${chipsHtml}</div>
                <span class="nc-status-tag ${stateCls}">${tagText}</span>
              </div>
            `;
          }).join('')}
        </div>
      `;
      return;
    }

    const doneCount = (v.pickedPlayerIds || []).length;
    const totalCount = v.requiredPickers || 1;
    const maxNum = v.maxNumber || 5;

    if (snap.viewerRole === 'DISPLAY' || snap.selfSpectating) {
      const tiles = [];
      for (let n = 1; n <= maxNum; n++) {
        tiles.push(`<div class="nc-num-btn is-preview">${n}</div>`);
      }
      canvas.innerHTML = `
        <div class="bomb-topic-title" style="font-size:${snap.viewerRole === 'DISPLAY' ? '26px' : '20px'};margin:4px 0 8px;">比手势互骗 · 暗选 1~${maxNum}</div>
        <p class="caption-muted" style="margin-bottom:16px;">撞号全喝 · 全员不撞则选最小数独喝</p>
        <div class="nc-grid cols-${Math.min(maxNum, 5)}">${tiles.join('')}</div>
        <p class="caption-muted" style="margin-top:16px;font-size:15px;">已锁定 ${doneCount} / ${totalCount} · <span id="nc-cd"></span></p>
      `;
      bindCountdown('nc-cd', v.deadlineMs);
      return;
    }

    const sig = `nc-play-${snap.roundNumber}-${maxNum}-${v.myPickedNumber || 'none'}`;
    if (App.stageDomSig === sig && document.getElementById('nc-progress')) {
      document.getElementById('nc-progress').textContent = `已锁定 ${doneCount}/${totalCount}`;
      bindCountdown('nc-cd', v.deadlineMs);
      return;
    }
    App.stageDomSig = sig;

    const buttons = [];
    for (let n = 1; n <= maxNum; n++) {
      const picked = v.myPickedNumber === n;
      buttons.push(`
        <button type="button" class="nc-num-btn ${picked ? 'is-picked' : ''}" data-num="${n}" ${v.myPickedNumber ? 'disabled' : ''}>
          <span>${n}</span>
        </button>
      `);
    }

    const hintText = v.myPickedNumber
      ? `已暗锁数字「${v.myPickedNumber}」，抬头看看谁在慌！`
      : '先抬头眼神试探或比手势忽悠，再点选一个数字';

    canvas.innerHTML = `
      <div class="caption-muted" style="margin-bottom:6px;"><span id="nc-progress">已锁定 ${doneCount}/${totalCount}</span> · <span id="nc-cd"></span></div>
      <div style="font-size:15px;font-weight:600;margin-bottom:16px;">${hintText}</div>
      <div class="nc-grid cols-${Math.min(maxNum, 5)}">${buttons.join('')}</div>
    `;
    bindCountdown('nc-cd', v.deadlineMs);

    if (!v.myPickedNumber) {
      canvas.querySelectorAll('.nc-num-btn').forEach((btn) => {
        btn.onclick = () => {
          Sound.tap();
          sendWs('GAME_ACTION', {
            actionType: 'PICK_NUMBER',
            number: Number(btn.getAttribute('data-num'))
          });
        };
      });
    }
  }

  // --- 游戏 I：无声影帝 ---
  function renderSilentActor(canvas, snap, players) {
    const v = snap.gameView;
    if (!v) return;

    const seatMap = {};
    (players || []).forEach((p) => { seatMap[p.playerId] = p.seatNumber; });

    if (v.phase === 'VOTING' && App.lastSilentPhase === 'OBSERVING') {
      Sound.tick(true);
      triggerHapticFlash([80, 40, 80], false);
      speakDealer('观察时间到，低头一键投票揪出影帝！');
    }
    App.lastSilentPhase = v.phase;

    if (v.phase === 'FINISHED') {
      App.stageDomSig = 'sa-end-' + snap.roundNumber;
      const losers = new Set(v.loserPlayerIds || []);
      const tallies = v.tallies || [];
      const totalVotes = Math.max(1, tallies.reduce((acc, t) => acc + (t.votes || 0), 0));
      const actorColor = avatarColorFor(seatMap[v.revealedActorId] || 1);
      const outcomeCls = v.actorCaught ? 'caught' : 'escaped';
      const outcomeLabel = v.actorCaught ? '演技穿帮 · 影帝落网' : '完美隐身 · 影帝封神';

      canvas.innerHTML = `
        <div class="sa-reveal-hero ${outcomeCls}">
          <span class="ios-badge">${outcomeLabel}</span>
          <div class="sa-reveal-actor-row">
            <span class="avatar-circle" style="width:36px;height:36px;font-size:15px;background:${actorColor};">${escapeHtml(initialOf(v.revealedActorNickname))}</span>
            <strong style="font-size:20px;">${escapeHtml(v.revealedActorNickname || '')}</strong>
            <span class="sa-actor-pill">本局影帝</span>
          </div>
          <div class="sa-reveal-action">秘密动作：「${escapeHtml(v.revealedAction || '')}」</div>
        </div>
        <div class="ios-inset-list" style="margin-top:14px;">
          ${tallies.map((t, idx) => `
            <div class="ios-list-row ${losers.has(t.playerId) ? 'is-loser' : ''}">
              <div class="row-bar-fill" data-pct="${Math.round((t.votes / totalVotes) * 100)}"></div>
              <span style="display:inline-flex;align-items:center;gap:8px;">
                <span class="avatar-circle" style="width:24px;height:24px;font-size:11px;background:${avatarColorFor(seatMap[t.playerId] || (idx + 1))};">
                  ${escapeHtml(initialOf(t.nickname))}
                </span>
                <span>${escapeHtml(t.nickname)}</span>
                ${t.actor ? '<span class="sa-actor-pill">影帝</span>' : ''}
              </span>
              <span>${t.votes} 票</span>
            </div>
          `).join('')}
        </div>
      `;
      setTimeout(() => {
        requestAnimationFrame(() => {
          canvas.querySelectorAll('.row-bar-fill').forEach((bar) => {
            bar.style.width = bar.getAttribute('data-pct') + '%';
          });
        });
      }, 150);
      return;
    }

    // 阶段 1：抬头观察期（全员长按偷看身份底牌，防邻座瞄屏）
    if (v.phase === 'OBSERVING') {
      if (snap.viewerRole === 'DISPLAY' || snap.selfSpectating) {
        canvas.innerHTML = `
          <div class="sa-observe-ring"><span id="sa-obs-cd">25s</span></div>
          <div class="bomb-topic-title" style="font-size:${snap.viewerRole === 'DISPLAY' ? '28px' : '22px'};margin:10px 0 8px;">全员抬头互盯！</div>
          <p class="caption-muted" style="max-width:360px;">全场隐藏着 1 名【无声影帝】，盯紧每个人的眼神、表情与小动作！</p>
        `;
        bindCountdown('sa-obs-cd', v.phaseDeadlineMs);
        return;
      }

      const sig = `sa-obs-${snap.roundNumber}-${v.isActor ? '1' : '0'}-${v.secretAction || ''}`;
      if (App.stageDomSig === sig && document.getElementById('sa-obs-cd')) {
        bindCountdown('sa-obs-cd', v.phaseDeadlineMs);
        return;
      }
      App.stageDomSig = sig;

      const roleTitle = v.isActor ? '你是本局【无声影帝】' : '你是【酒桌侦探】';
      const secretBody = v.isActor
        ? `<div class="sa-role-badge actor">${roleTitle}</div>
           <div class="sa-action-text">${escapeHtml(v.secretAction || '')}</div>
           <div class="caption-muted" style="margin-top:6px;">趁倒计时结束前自然演完，别被看穿！</div>`
        : `<div class="sa-role-badge detective">${roleTitle}</div>
           <div class="sa-action-text">放下手机，抬头盯紧全场！</div>
           <div class="caption-muted" style="margin-top:6px;">找出正在偷偷做小动作的那个人</div>`;

      canvas.innerHTML = `
        <div style="display:flex;align-items:center;gap:8px;margin-bottom:14px;">
          <span class="ios-badge">抬头观察期</span>
          <span class="caption-muted">剩余 <strong id="sa-obs-cd">25s</strong> 后进入指认</span>
        </div>
        <div id="sa-peek-card" class="sa-peek-card">
          <div id="sa-peek-mask">
            <div class="quest-mask-title">按住此处偷看底牌</div>
            <div class="caption-muted" style="margin-top:6px;">看完松手自动隐藏，然后抬头观察全场</div>
          </div>
          <div id="sa-peek-secret" class="is-hidden">${secretBody}</div>
        </div>
      `;
      bindCountdown('sa-obs-cd', v.phaseDeadlineMs);

      const peekCard = document.getElementById('sa-peek-card');
      const maskEl = document.getElementById('sa-peek-mask');
      const secretEl = document.getElementById('sa-peek-secret');
      const showRole = (e) => {
        e.preventDefault();
        Sound.unlock();
        maskEl.classList.add('is-hidden');
        secretEl.classList.remove('is-hidden');
        peekCard.classList.add('is-peeking');
      };
      const hideRole = () => {
        maskEl.classList.remove('is-hidden');
        secretEl.classList.add('is-hidden');
        peekCard.classList.remove('is-peeking');
      };
      peekCard.addEventListener('pointerdown', showRole);
      peekCard.addEventListener('pointerup', hideRole);
      peekCard.addEventListener('pointercancel', hideRole);
      peekCard.addEventListener('pointerleave', hideRole);
      peekCard.addEventListener('contextmenu', (e) => e.preventDefault());
      return;
    }

    // 阶段 2：全员指认投票（影帝同样投出一张干扰票，防止邻座看出谁没点屏幕）
    const votedCount = (v.votedPlayerIds || []).length;
    const totalCount = v.requiredVoters || 1;

    if (snap.viewerRole === 'DISPLAY' || snap.selfSpectating) {
      canvas.innerHTML = `
        <span class="ios-badge">指认影帝</span>
        <div class="bomb-topic-title" style="font-size:${snap.viewerRole === 'DISPLAY' ? '28px' : '22px'};margin:14px 0;">谁是刚才的【无声影帝】？</div>
        <p class="caption-muted" style="font-size:16px;">已指认 ${votedCount} / ${totalCount} · <span id="sa-vote-cd"></span></p>
      `;
      bindCountdown('sa-vote-cd', v.phaseDeadlineMs);
      return;
    }

    const voteCandidates = (v.candidates || []).filter((c) => c.playerId !== snap.selfPlayerId);
    const sig = `sa-vote-${snap.roundNumber}-${v.myVotedTargetId || 'none'}-${voteCandidates.map((c) => c.playerId).join('.')}`;
    if (App.stageDomSig === sig && document.getElementById('sa-vote-progress')) {
      document.getElementById('sa-vote-progress').textContent = `已指认 ${votedCount}/${totalCount}`;
      bindCountdown('sa-vote-cd', v.phaseDeadlineMs);
      return;
    }
    App.stageDomSig = sig;

    const actorTip = v.isActor
      ? `<div class="sa-actor-decoy-hint">你是影帝 · 请随手投一位朋友伪装自己</div>`
      : `<div style="font-size:18px;font-weight:700;margin:4px 0 14px;">你怀疑谁是刚才的【无声影帝】？</div>`;

    canvas.innerHTML = `
      <div style="display:flex;align-items:center;gap:8px;margin-bottom:8px;">
        <span class="ios-badge">指认影帝</span>
        <span class="caption-muted"><span id="sa-vote-progress">已指认 ${votedCount}/${totalCount}</span> · <span id="sa-vote-cd"></span></span>
      </div>
      ${actorTip}
      <div class="ios-vote-grid">
        ${voteCandidates.map((c, idx) => {
          const picked = v.myVotedTargetId === c.playerId;
          const color = avatarColorFor(seatMap[c.playerId] || (idx + 1));
          return `<button type="button" class="ios-vote-card ${picked ? 'is-selected' : ''}"
                          data-target="${escapeHtml(c.playerId)}" ${v.myVotedTargetId ? 'disabled' : ''}>
            <span class="avatar-circle" style="background:${color};">${escapeHtml(initialOf(c.nickname))}</span>
            <span style="flex:1;overflow:hidden;text-overflow:ellipsis;white-space:nowrap;">${escapeHtml(c.nickname)}</span>
          </button>`;
        }).join('')}
      </div>
    `;
    bindCountdown('sa-vote-cd', v.phaseDeadlineMs);

    if (!v.myVotedTargetId) {
      canvas.querySelectorAll('.ios-vote-card').forEach((btn) => {
        btn.onclick = () => {
          Sound.tap();
          sendWs('GAME_ACTION', {
            actionType: 'CAST_VOTE',
            targetPlayerId: btn.getAttribute('data-target')
          });
        };
      });
    }
  }

  function bindCountdown(elId, deadlineMs) {
    clearInterval(App.countdownTimer);
    const update = () => {
      const el = document.getElementById(elId);
      if (!el || !deadlineMs) return;
      const sec = Math.max(0, Math.ceil((deadlineMs - serverNow()) / 1000));
      el.textContent = `${sec}s`;
    };
    update();
    App.countdownTimer = setInterval(update, 500);
  }

  const AWARD_COLORS = {
    mvp_drinker: '#FF3B30',
    sober_fox: '#5856D6',
    tactician: '#FF9500',
    spy_actor: '#007AFF',
    detective: '#34C759',
    self_boom: '#FF2D55'
  };

  function switchReportTab(tab) {
    App.reportTabPref = (tab === 'awards' || tab === 'archives') ? tab : 'ledger';
    document.querySelectorAll('#report-tab-seg .ios-seg-btn').forEach((b) => {
      b.classList.toggle('active', b.getAttribute('data-tab') === App.reportTabPref);
    });
    document.getElementById('report-tab-ledger').classList.toggle('is-hidden', App.reportTabPref !== 'ledger');
    document.getElementById('report-tab-awards').classList.toggle('is-hidden', App.reportTabPref !== 'awards');
    document.getElementById('report-tab-archives').classList.toggle('is-hidden', App.reportTabPref !== 'archives');
    if (App.reportTabPref === 'archives') {
      loadArchivesList();
    }
  }

  function renderReportModalContent(report, isHost) {
    if (!report) return;
    document.getElementById('report-round-summary').textContent = `本场累计完成 ${report.completedRounds || 0} 局`;
    const board = document.getElementById('report-leaderboard');
    const rows = report.leaderboard || [];
    board.innerHTML = rows.length
      ? rows.map((r, i) => `
          <div class="ios-list-row ${i === 0 && r.totalUnits > 0 ? 'is-loser' : ''}">
            <span>${escapeHtml(r.nickname)}</span>
            <span>${r.totalUnits} 杯（${r.penaltyCount} 次）</span>
          </div>`).join('')
      : `<div class="ios-list-row"><span class="caption-muted">暂无罚酒记录</span></div>`;

    const logsEl = document.getElementById('report-logs');
    const logs = report.recentPenalties || [];
    logsEl.innerHTML = logs.length
      ? logs.map((l) => `
          <div class="ios-list-row" style="font-size:13px;">
            <span><strong>${escapeHtml(l.nickname)}</strong> · ${escapeHtml(l.gameName)}<br/><span class="caption-muted">${escapeHtml(l.reason)}</span></span>
            <span style="color:var(--ios-red);font-weight:600;flex-shrink:0;margin-left:10px;">+${l.units} 杯</span>
          </div>`).join('')
      : `<div class="ios-list-row"><span class="caption-muted">暂无明细</span></div>`;

    const awardsEl = document.getElementById('report-awards-list');
    const awards = report.awards || [];
    awardsEl.innerHTML = awards.length
      ? awards.map((a) => `
          <div class="award-card">
            <div class="award-badge-circle" style="background:${AWARD_COLORS[a.badgeKey] || '#007AFF'};">${escapeHtml(initialOf(a.title))}</div>
            <div class="award-body">
              <div class="award-title">${escapeHtml(a.title)}</div>
              <div class="award-detail">${escapeHtml(a.detail)}</div>
            </div>
            <div class="award-winner">${escapeHtml(a.nickname)}</div>
          </div>`).join('')
      : `<p class="caption-muted" style="text-align:center;padding:16px 0;">多玩几局后自动生成今晚封神榜</p>`;

    document.getElementById('btn-reset-stats').classList.toggle('is-hidden', !isHost);
    document.getElementById('btn-show-awards').classList.toggle('is-hidden', !(isHost && awards.length > 0));
    const archiveBtn = document.getElementById('btn-archive-now');
    if (archiveBtn) {
      archiveBtn.classList.toggle('is-hidden', !(isHost && (report.completedRounds || 0) > 0));
    }
    const posterBtn = document.getElementById('btn-generate-poster');
    if (posterBtn) {
      posterBtn.disabled = rows.length === 0;
    }
  }

  async function loadLibraryPrompts() {
    const listEl = document.getElementById('library-list');
    const countEl = document.getElementById('library-count-label');
    if (!listEl) return;
    listEl.innerHTML = `<div class="library-row"><span class="caption-muted">加载中...</span></div>`;
    try {
      const res = await fetch(`/api/prompts?category=${encodeURIComponent(App.libraryCatPref)}`, { cache: 'no-store' });
      const items = res.ok ? await res.json() : [];
      if (countEl) countEl.textContent = `已保存题目（${items.length} 条）`;
      if (!items.length) {
        listEl.innerHTML = `<div class="library-row"><span class="caption-muted">该分类暂无自定义题目，粘贴几条专属梗吧</span></div>`;
        return;
      }
      listEl.innerHTML = items.map((it) => `
        <div class="library-row">
          <span class="library-text">${escapeHtml(it.text)}</span>
          <button type="button" class="library-del-btn" data-del-prompt="${it.id}">删除</button>
        </div>
      `).join('');
      listEl.querySelectorAll('[data-del-prompt]').forEach((btn) => {
        btn.onclick = async () => {
          Sound.tap();
          const id = btn.getAttribute('data-del-prompt');
          await fetch(`/api/prompts/${encodeURIComponent(id)}`, { method: 'DELETE' });
          showToast('已删除该条题目');
          loadLibraryPrompts();
        };
      });
    } catch (_) {
      listEl.innerHTML = `<div class="library-row"><span class="caption-muted">加载失败，请重试</span></div>`;
    }
  }

  function openLibrarySheet() {
    openSheet('modal-library');
    loadLibraryPrompts();
  }

  async function loadArchivesList() {
    const el = document.getElementById('archives-list');
    if (!el) return;
    el.innerHTML = `<div class="library-row"><span class="caption-muted">加载历史归档...</span></div>`;
    try {
      const res = await fetch('/api/archives', { cache: 'no-store' });
      const list = res.ok ? await res.json() : [];
      if (!list.length) {
        el.innerHTML = `<div class="library-row"><span class="caption-muted">暂无历史酒局归档，散场点「亮出封神榜」或「归档本场」自动保存</span></div>`;
        return;
      }
      el.innerHTML = list.map((a) => {
        const dt = new Date(a.createdAtMs);
        const dateStr = `${dt.getMonth() + 1}/${dt.getDate()} ${String(dt.getHours()).padStart(2, '0')}:${String(dt.getMinutes()).padStart(2, '0')}`;
        return `
          <button type="button" class="archive-row" data-archive-id="${a.id}">
            <div>
              <div class="archive-title">房间 ${escapeHtml(a.roomCode)} · ${a.completedRounds} 局 · 共 ${a.totalCups} 杯</div>
              <div class="archive-meta">${dateStr} · ${a.playerCount} 人 · 锅王：${escapeHtml(a.mvpNickname)}</div>
            </div>
            <span class="ios-badge">生成长图</span>
          </button>
        `;
      }).join('');
      el.querySelectorAll('[data-archive-id]').forEach((btn) => {
        btn.onclick = async () => {
          Sound.tap();
          const id = btn.getAttribute('data-archive-id');
          try {
            const detailRes = await fetch(`/api/archives/${encodeURIComponent(id)}`, { cache: 'no-store' });
            if (detailRes.ok) {
              const detail = await detailRes.json();
              openPosterPreview(detail.report, detail.roomCode, detail.createdAtMs);
            }
          } catch (_) {
            showToast('读取归档失败', 'ERROR');
          }
        };
      });
    } catch (_) {
      el.innerHTML = `<div class="library-row"><span class="caption-muted">读取归档失败</span></div>`;
    }
  }

  function drawRoundedRect(ctx, x, y, w, h, r) {
    ctx.beginPath();
    ctx.moveTo(x + r, y);
    ctx.arcTo(x + w, y, x + w, y + h, r);
    ctx.arcTo(x + w, y + h, x, y + h, r);
    ctx.arcTo(x, y + h, x, y, r);
    ctx.arcTo(x, y, x + w, y, r);
    ctx.closePath();
  }

  function openPosterPreview(report, roomCode, timestampMs) {
    if (!report) {
      showToast('暂无战绩数据', 'WARN');
      return;
    }
    const isDark = document.documentElement.getAttribute('data-theme') === 'dark';
    const rows = report.leaderboard || [];
    const awards = report.awards || [];
    const totalCups = Math.round(rows.reduce((sum, r) => sum + (r.totalUnits || 0), 0) * 10) / 10;

    const W = 750;
    const pad = 40;
    const kpiH = 112;
    const awardsSectionH = awards.length ? (52 + awards.length * 86 + 24) : 0;
    const boardSectionH = 52 + Math.max(1, rows.length) * 64 + 34;
    const H = 220 + kpiH + 34 + awardsSectionH + boardSectionH + 92;

    const dpr = 2;
    const canvas = document.createElement('canvas');
    canvas.width = W * dpr;
    canvas.height = H * dpr;
    const ctx = canvas.getContext('2d');
    ctx.scale(dpr, dpr);

    const bg = isDark ? '#0b0b0d' : '#f2f2f7';
    const cardBg = isDark ? '#1c1c1e' : '#ffffff';
    const cardSubBg = isDark ? '#2c2c2e' : '#f5f5f9';
    const label = isDark ? '#f5f5f7' : '#1c1c1e';
    const subLabel = isDark ? 'rgba(235,235,245,0.62)' : 'rgba(60,60,67,0.62)';
    const sep = isDark ? 'rgba(255,255,255,0.08)' : 'rgba(60,60,67,0.1)';

    ctx.fillStyle = bg;
    ctx.fillRect(0, 0, W, H);

    // 顶部标题区
    const dt = new Date(timestampMs || Date.now());
    const dateStr = `${dt.getFullYear()}.${String(dt.getMonth() + 1).padStart(2, '0')}.${String(dt.getDate()).padStart(2, '0')} ${String(dt.getHours()).padStart(2, '0')}:${String(dt.getMinutes()).padStart(2, '0')}`;
    ctx.fillStyle = '#007AFF';
    ctx.font = '600 22px -apple-system, BlinkMacSystemFont, "PingFang SC", sans-serif';
    ctx.fillText(`TIPSY ENGINE · 房间 ${roomCode || '----'}`, pad, 76);

    ctx.fillStyle = label;
    ctx.font = '800 50px -apple-system, BlinkMacSystemFont, "PingFang SC", sans-serif';
    ctx.fillText('今晚微醺战报', pad, 138);

    ctx.fillStyle = subLabel;
    ctx.font = '500 22px -apple-system, BlinkMacSystemFont, "PingFang SC", sans-serif';
    ctx.fillText(dateStr, pad, 178);

    // 3 格核心数据卡片
    let y = 212;
    const kpis = [
      { title: '完成局数', val: `${report.completedRounds || 0} 局`, color: '#007AFF' },
      { title: '全桌共饮', val: `${totalCups} 杯`, color: '#FF3B30' },
      { title: '参战酒友', val: `${rows.length} 人`, color: '#34C759' }
    ];
    const gap = 16;
    const tileW = (W - pad * 2 - gap * 2) / 3;
    kpis.forEach((k, idx) => {
      const x = pad + idx * (tileW + gap);
      drawRoundedRect(ctx, x, y, tileW, kpiH, 22);
      ctx.fillStyle = cardBg;
      ctx.fill();
      ctx.fillStyle = subLabel;
      ctx.font = '600 20px -apple-system, BlinkMacSystemFont, "PingFang SC", sans-serif';
      ctx.fillText(k.title, x + 22, y + 38);
      ctx.fillStyle = k.color;
      ctx.font = '800 34px -apple-system, BlinkMacSystemFont, "PingFang SC", sans-serif';
      ctx.fillText(k.val, x + 22, y + 86);
    });
    y += kpiH + 34;

    // 封神榜区块
    if (awards.length) {
      ctx.fillStyle = subLabel;
      ctx.font = '700 22px -apple-system, BlinkMacSystemFont, "PingFang SC", sans-serif';
      ctx.fillText('今晚封神榜', pad + 6, y + 26);
      y += 44;

      awards.forEach((a) => {
        drawRoundedRect(ctx, pad, y, W - pad * 2, 74, 20);
        ctx.fillStyle = cardBg;
        ctx.fill();

        const badgeColor = AWARD_COLORS[a.badgeKey] || '#007AFF';
        ctx.beginPath();
        ctx.arc(pad + 38, y + 37, 22, 0, Math.PI * 2);
        ctx.fillStyle = badgeColor;
        ctx.fill();
        ctx.fillStyle = '#ffffff';
        ctx.font = '700 22px -apple-system, BlinkMacSystemFont, "PingFang SC", sans-serif';
        ctx.textAlign = 'center';
        ctx.fillText(initialOf(a.title), pad + 38, y + 45);
        ctx.textAlign = 'left';

        ctx.fillStyle = label;
        ctx.font = '700 24px -apple-system, BlinkMacSystemFont, "PingFang SC", sans-serif';
        ctx.fillText(a.title, pad + 76, y + 33);

        ctx.fillStyle = subLabel;
        ctx.font = '500 19px -apple-system, BlinkMacSystemFont, "PingFang SC", sans-serif';
        ctx.fillText(a.detail || '', pad + 76, y + 60);

        ctx.fillStyle = badgeColor;
        ctx.font = '800 25px -apple-system, BlinkMacSystemFont, "PingFang SC", sans-serif';
        ctx.textAlign = 'right';
        ctx.fillText(a.nickname || '', W - pad - 22, y + 45);
        ctx.textAlign = 'left';

        y += 86;
      });
      y += 20;
    }

    // 酒量排行榜区块
    ctx.fillStyle = subLabel;
    ctx.font = '700 22px -apple-system, BlinkMacSystemFont, "PingFang SC", sans-serif';
    ctx.fillText('全桌酒量排行', pad + 6, y + 26);
    y += 44;

    const listH = Math.max(1, rows.length) * 64 + 12;
    drawRoundedRect(ctx, pad, y, W - pad * 2, listH, 22);
    ctx.fillStyle = cardBg;
    ctx.fill();

    const maxUnits = Math.max(0.5, ...rows.map((r) => r.totalUnits || 0));
    rows.forEach((r, idx) => {
      const rowY = y + 6 + idx * 64;
      if (idx > 0) {
        ctx.fillStyle = sep;
        ctx.fillRect(pad + 22, rowY, W - pad * 2 - 44, 1);
      }
      const barPct = Math.min(1, (r.totalUnits || 0) / maxUnits);
      if (barPct > 0) {
        drawRoundedRect(ctx, pad + 12, rowY + 8, Math.max(24, (W - pad * 2 - 24) * barPct), 48, 12);
        ctx.fillStyle = idx === 0 ? 'rgba(255,59,48,0.12)' : cardSubBg;
        ctx.fill();
      }
      ctx.fillStyle = idx === 0 && r.totalUnits > 0 ? '#FF3B30' : label;
      ctx.font = '700 24px -apple-system, BlinkMacSystemFont, "PingFang SC", sans-serif';
      ctx.fillText(`${idx + 1}. ${r.nickname}`, pad + 26, rowY + 40);

      ctx.textAlign = 'right';
      ctx.fillText(`${r.totalUnits} 杯 · ${r.penaltyCount} 次`, W - pad - 26, rowY + 40);
      ctx.textAlign = 'left';
    });
    y += listH + 46;

    // 底部水印
    ctx.fillStyle = subLabel;
    ctx.font = '500 20px -apple-system, BlinkMacSystemFont, "PingFang SC", sans-serif';
    ctx.textAlign = 'center';
    ctx.fillText('酒局房间 · 线下聚会微醺引擎', W / 2, y);
    ctx.textAlign = 'left';

    const dataUrl = canvas.toDataURL('image/png');
    document.getElementById('poster-preview-img').src = dataUrl;
    const dl = document.getElementById('btn-download-poster');
    dl.href = dataUrl;
    dl.download = `tipsy-report-${roomCode || 'party'}.png`;
    openSheet('modal-poster');
  }

  function escapeHtml(str) {
    if (str == null) return '';
    return String(str)
      .replace(/&/g, '&amp;')
      .replace(/</g, '&lt;')
      .replace(/>/g, '&gt;')
      .replace(/"/g, '&quot;');
  }

  function initBindings() {
    applyTheme(localStorage.getItem(THEME_KEY) || 'light');
    loadPromptPacks();

    const voiceToggle = document.getElementById('btn-voice-toggle');
    if (voiceToggle) {
      voiceToggle.onclick = () => {
        Sound.unlock();
        Sound.tap();
        App.voiceEnabled = !App.voiceEnabled;
        voiceToggle.textContent = App.voiceEnabled ? '语音 开' : '语音 关';
        if (App.voiceEnabled) {
          speakDealer('荷官语音播报已开启');
        }
      };
    }

    document.getElementById('btn-theme-toggle').onclick = () => {
      Sound.tap();
      const cur = document.documentElement.getAttribute('data-theme');
      applyTheme(cur === 'dark' ? 'light' : 'dark');
    };

    const nickInput = document.getElementById('input-nickname');
    const codeInput = document.getElementById('input-room-code');

    const lastNick = localStorage.getItem(NICK_KEY);
    if (lastNick) nickInput.value = lastNick;

    const params = new URLSearchParams(location.search);
    const urlRoom = params.get('room');
    const urlRole = (params.get('role') || 'PLAYER').toUpperCase();
    if (urlRoom) codeInput.value = urlRoom.trim();

    document.getElementById('btn-create-room').onclick = async () => {
      Sound.unlock();
      Sound.tap();
      const nick = nickInput.value.trim();
      if (!nick) {
        showToast('请先填写你的昵称', 'WARN');
        nickInput.focus();
        return;
      }
      try {
        const res = await fetch('/api/rooms', { method: 'POST' });
        const data = await res.json();
        App.lanUrls = data.lanJoinUrls || [];
        codeInput.value = data.roomCode;
        connectAndEnter('JOIN', { roomCode: data.roomCode, nickname: nick, role: 'PLAYER' });
      } catch (_) {
        showToast('创建房间失败，请检查网络连接', 'ERROR');
      }
    };

    document.getElementById('btn-join-room').onclick = () => {
      Sound.unlock();
      Sound.tap();
      const nick = nickInput.value.trim();
      const code = codeInput.value.trim();
      if (!nick) {
        showToast('请先填写你的昵称', 'WARN');
        nickInput.focus();
        return;
      }
      if (!code) {
        showToast('请输入 4 位房间号码', 'WARN');
        codeInput.focus();
        return;
      }
      const saved = loadSavedSession();
      if (saved && saved.roomCode === code && saved.playerToken && saved.role === 'PLAYER' && saved.nickname === nick) {
        connectAndEnter('RECONNECT', saved);
      } else {
        connectAndEnter('JOIN', { roomCode: code, nickname: nick, role: 'PLAYER' });
      }
    };

    document.getElementById('btn-join-display').onclick = async () => {
      Sound.unlock();
      Sound.tap();
      let code = codeInput.value.trim();
      if (!code) {
        const res = await fetch('/api/rooms', { method: 'POST' });
        const data = await res.json();
        code = data.roomCode;
        codeInput.value = code;
      }
      connectAndEnter('JOIN', { roomCode: code, nickname: 'DISPLAY', role: 'DISPLAY' });
    };

    // 串烧与天灾/暗线控制台绑定
    document.querySelectorAll('#playlist-intensity-seg .ios-seg-btn').forEach((btn) => {
      btn.onclick = () => {
        Sound.tap();
        App.playlistIntensityPref = btn.getAttribute('data-intensity');
        sendWs('ROOM_COMMAND', { command: 'SET_ROGUELIKE_CONFIG', intensity: App.playlistIntensityPref });
      };
    });

    document.getElementById('toggle-modifiers').onchange = (e) => {
      sendWs('ROOM_COMMAND', { command: 'SET_ROGUELIKE_CONFIG', modifiersEnabled: e.target.checked });
    };
    document.getElementById('toggle-quests').onchange = (e) => {
      sendWs('ROOM_COMMAND', { command: 'SET_ROGUELIKE_CONFIG', autoQuests: e.target.checked });
    };
    document.getElementById('btn-roll-modifier').onclick = () => {
      Sound.tap();
      sendWs('ROOM_COMMAND', { command: 'ROLL_MODIFIER' });
    };
    document.getElementById('btn-assign-quests').onclick = () => {
      Sound.tap();
      sendWs('ROOM_COMMAND', { command: 'ASSIGN_QUESTS' });
    };
    document.getElementById('btn-start-playlist').onclick = () => {
      Sound.tap();
      sendWs('ROOM_COMMAND', {
        command: 'START_PLAYLIST',
        intensity: App.playlistIntensityPref,
        modifiersEnabled: document.getElementById('toggle-modifiers').checked,
        autoQuests: document.getElementById('toggle-quests').checked
      });
    };

    document.getElementById('btn-random-game').onclick = () => {
      Sound.tap();
      sendWs('ROOM_COMMAND', { command: 'RANDOM_GAME' });
    };
    document.getElementById('btn-host-advance').onclick = () => {
      Sound.tap();
      sendWs('ROOM_COMMAND', { command: 'ADVANCE_PHASE' });
    };
    document.getElementById('btn-host-skip-turn').onclick = () => {
      Sound.tap();
      sendWs('ROOM_COMMAND', { command: 'SKIP_CURRENT_TURN' });
    };
    document.getElementById('btn-host-reroll').onclick = () => {
      Sound.tap();
      sendWs('ROOM_COMMAND', { command: 'REROLL_PROMPT' });
    };
    document.getElementById('btn-host-abort').onclick = () => {
      Sound.tap();
      sendWs('ROOM_COMMAND', { command: 'BACK_TO_LOBBY' });
    };

    const submitRename = () => {
      const inp = document.getElementById('input-rename-nick');
      const nextNick = (inp.value || '').trim();
      if (!nextNick || nextNick.length > 12) {
        showToast('请输入 1~12 字的新昵称', 'WARN');
        inp.focus();
        return;
      }
      Sound.tap();
      sendWs('RENAME', { nickname: nextNick });
      closeSheet('modal-rename');
    };
    document.getElementById('btn-confirm-rename').onclick = submitRename;
    document.getElementById('input-rename-nick').onkeydown = (e) => {
      if (e.key === 'Enter') {
        e.preventDefault();
        submitRename();
      }
    };

    document.getElementById('btn-member-transfer-host').onclick = () => {
      const target = App.selectedMemberTarget;
      if (!target) return;
      Sound.tap();
      sendWs('ROOM_COMMAND', { command: 'TRANSFER_HOST', targetPlayerId: target.playerId });
      closeSheet('modal-member-actions');
    };
    document.getElementById('btn-member-kick').onclick = () => {
      const target = App.selectedMemberTarget;
      if (!target) return;
      Sound.tap();
      sendWs('ROOM_COMMAND', { command: 'KICK_PLAYER', targetPlayerId: target.playerId });
      closeSheet('modal-member-actions');
    };
    document.getElementById('btn-replay-same').onclick = () => {
      Sound.tap();
      if (App.snapshot && App.snapshot.activeGame) {
        const opts = App.snapshot.activeGame.id === 'shady_vote' ? { mode: App.shadyModePref } : {};
        sendWs('ROOM_COMMAND', { command: 'START_GAME', gameId: App.snapshot.activeGame.id, options: opts });
      }
    };
    document.getElementById('btn-next-random').onclick = () => {
      Sound.tap();
      const cmdName = (App.snapshot && App.snapshot.playlist && App.snapshot.playlist.enabled)
        ? 'NEXT_PLAYLIST_GAME' : 'RANDOM_GAME';
      sendWs('ROOM_COMMAND', { command: cmdName });
    };
    document.getElementById('btn-back-lobby').onclick = () => {
      Sound.tap();
      sendWs('ROOM_COMMAND', { command: 'BACK_TO_LOBBY' });
    };

    // 惩罚窗口放弃使用道具
    document.getElementById('btn-skip-penalty-window').onclick = () => {
      Sound.tap();
      sendWs('USE_ITEM', { skip: true });
      closeSheet('modal-penalty-window');
    };

    // 暗线查看（长按显示、松手隐藏防偷窥）与宣告
    document.getElementById('btn-open-quest').onclick = () => {
      Sound.tap();
      const q = App.snapshot ? App.snapshot.myQuest : null;
      const maskEl = document.getElementById('quest-masked-hint');
      const secEl = document.getElementById('quest-secret-text');
      const claimBtn = document.getElementById('btn-claim-quest');

      maskEl.classList.remove('is-hidden');
      secEl.classList.add('is-hidden');

      if (!q) {
        maskEl.textContent = '当前尚未分配暗线（房主可在大厅派发）';
        secEl.textContent = '';
        claimBtn.disabled = true;
      } else if (q.status !== 'ACTIVE') {
        maskEl.textContent = q.status === 'COMPLETED' ? '本轮暗线已完成' : '本轮暗线已被识破';
        secEl.textContent = q.taskText;
        claimBtn.disabled = true;
      } else {
        maskEl.textContent = '按住此处偷看你的暗线任务';
        secEl.textContent = q.taskText;
        claimBtn.disabled = false;
      }
      openSheet('modal-quest');
    };

    const peekBox = document.getElementById('quest-peek-box');
    const showSecret = (e) => {
      e.preventDefault();
      const q = App.snapshot ? App.snapshot.myQuest : null;
      if (!q || !q.taskText) return;
      document.getElementById('quest-masked-hint').classList.add('is-hidden');
      document.getElementById('quest-secret-text').classList.remove('is-hidden');
    };
    const hideSecret = () => {
      document.getElementById('quest-masked-hint').classList.remove('is-hidden');
      document.getElementById('quest-secret-text').classList.add('is-hidden');
    };
    peekBox.addEventListener('pointerdown', showSecret);
    peekBox.addEventListener('pointerup', hideSecret);
    peekBox.addEventListener('pointercancel', hideSecret);
    peekBox.addEventListener('pointerleave', hideSecret);
    peekBox.addEventListener('contextmenu', (e) => e.preventDefault());

    document.getElementById('btn-claim-quest').onclick = () => {
      Sound.tap();
      closeSheet('modal-quest');
      sendWs('REPORT_QUEST', { action: 'CLAIM_COMPLETE' });
    };

    // 拍案举报选人
    document.getElementById('btn-open-accuse').onclick = () => {
      Sound.tap();
      const candidates = ((App.snapshot && App.snapshot.players) || [])
        .filter((p) => p.online && p.playerId !== App.playerId);
      openTargetPicker(
        '拍案举报 · 怀疑谁在做暗线？',
        '抓中则对方罚 1 杯且你得 1 张卡；抓错则你自罚 1 杯（45s 冷却）',
        candidates,
        (suspectId) => sendWs('REPORT_QUEST', { action: 'ACCUSE_PLAYER', targetPlayerId: suspectId })
      );
    };

    // 分享与记账抽屉
    document.getElementById('btn-room-share').onclick = () => {
      Sound.tap();
      document.getElementById('share-big-code').textContent = App.roomCode;
      const qrImg = document.getElementById('share-qr-img');
      if (qrImg) {
        qrImg.src = `/api/rooms/${encodeURIComponent(App.roomCode)}/qrcode.svg`;
      }
      const list = document.getElementById('share-urls-list');
      const currentJoinUrl = `${location.origin}/r/${App.roomCode}`;
      const urls = App.lanUrls.length ? App.lanUrls : [currentJoinUrl];
      list.innerHTML = `<div>同 Wi-Fi 下可直接扫码或打开：</div>`
        + urls.map((u) => `<div class="ios-url-pill">${escapeHtml(u)}</div>`).join('');
      openSheet('modal-share');
    };

    document.getElementById('btn-copy-link').onclick = async () => {
      Sound.tap();
      const url = (App.lanUrls && App.lanUrls[0]) || `${location.origin}/r/${App.roomCode}`;
      try {
        await navigator.clipboard.writeText(url);
        showToast('房间链接已复制');
        closeSheet('modal-share');
      } catch (_) {
        showToast('房间号：' + App.roomCode);
      }
    };

    document.getElementById('btn-open-display-tab').onclick = () => {
      window.open(`/?room=${encodeURIComponent(App.roomCode)}&role=DISPLAY`, '_blank');
    };

    document.getElementById('btn-open-report').onclick = () => {
      Sound.tap();
      if (App.snapshot) renderReportModalContent(App.snapshot.report, App.snapshot.selfIsHost);
      switchReportTab(App.reportTabPref);
      openSheet('modal-report');
    };

    document.querySelectorAll('#report-tab-seg .ios-seg-btn').forEach((btn) => {
      btn.onclick = () => {
        Sound.tap();
        switchReportTab(btn.getAttribute('data-tab'));
      };
    });

    document.getElementById('btn-show-awards').onclick = () => {
      Sound.tap();
      sendWs('ROOM_COMMAND', { command: 'SHOW_AWARDS' });
    };

    const posterBtn = document.getElementById('btn-generate-poster');
    if (posterBtn) {
      posterBtn.onclick = () => {
        Sound.tap();
        if (App.snapshot && App.snapshot.report) {
          openPosterPreview(App.snapshot.report, App.roomCode, Date.now());
        }
      };
    }

    const archiveNowBtn = document.getElementById('btn-archive-now');
    if (archiveNowBtn) {
      archiveNowBtn.onclick = async () => {
        Sound.tap();
        try {
          const res = await fetch(`/api/rooms/${encodeURIComponent(App.roomCode)}/archive`, { method: 'POST' });
          if (res.ok) {
            showToast('本场战绩已保存到历史归档');
          } else {
            const err = await res.json().catch(() => null);
            showToast((err && err.message) || '归档失败', 'ERROR');
          }
        } catch (_) {
          showToast('归档请求失败', 'ERROR');
        }
      };
    }

    // 永久题库管理绑定
    const openLibBtn = document.getElementById('btn-open-library');
    if (openLibBtn) {
      openLibBtn.onclick = () => { Sound.tap(); openLibrarySheet(); };
    }
    const jumpLibBtn = document.getElementById('btn-jump-library');
    if (jumpLibBtn) {
      jumpLibBtn.onclick = () => {
        Sound.tap();
        closeSheet('modal-prompt');
        openLibrarySheet();
      };
    }
    document.querySelectorAll('#library-cat-seg .ios-seg-btn').forEach((btn) => {
      btn.onclick = () => {
        Sound.tap();
        App.libraryCatPref = btn.getAttribute('data-cat');
        document.querySelectorAll('#library-cat-seg .ios-seg-btn').forEach((b) =>
          b.classList.toggle('active', b === btn)
        );
        loadLibraryPrompts();
      };
    });
    const batchImportBtn = document.getElementById('btn-batch-import');
    if (batchImportBtn) {
      batchImportBtn.onclick = async () => {
        Sound.tap();
        const ta = document.getElementById('input-batch-prompts');
        const text = ta.value.trim();
        if (!text) {
          showToast('请先输入或粘贴题目（每行一条）', 'WARN');
          return;
        }
        try {
          const res = await fetch('/api/prompts/batch', {
            method: 'POST',
            headers: { 'Content-Type': 'application/json' },
            body: JSON.stringify({ category: App.libraryCatPref, text })
          });
          if (res.ok) {
            const result = await res.json();
            ta.value = '';
            showToast(`成功导入 ${result.added} 条${result.skipped ? `（跳过 ${result.skipped} 条）` : ''}`);
            loadLibraryPrompts();
          } else {
            const err = await res.json().catch(() => null);
            showToast((err && err.message) || '导入失败', 'ERROR');
          }
        } catch (_) {
          showToast('网络请求失败', 'ERROR');
        }
      };
    }

    // 匿名投稿抽屉绑定
    const PROMPT_PLACEHOLDERS = {
      SHADY_VOTE: '例如：在座谁最像会偷吃朋友外卖还不承认的人？',
      BOMB_PASS: '例如：说出一个绝对不会带前任去的地方',
      TEAM_SYNC: '请用 / 分隔两个选项，例如：吃火锅 / 吃烧烤',
      SILENT_ACTOR: '例如：自然地端起酒杯假装喝一口再放回桌面'
    };

    document.getElementById('btn-open-prompt').onclick = () => {
      Sound.tap();
      const pending = App.snapshot ? (App.snapshot.pendingCustomPrompts || 0) : 0;
      document.getElementById('prompt-queue-cap').textContent =
        `投稿完全匿名，优先抽中（当前待抽自定义题：${pending} 条）`;
      openSheet('modal-prompt');
    };

    document.querySelectorAll('#prompt-cat-seg .ios-seg-btn').forEach((btn) => {
      btn.onclick = () => {
        Sound.tap();
        App.promptCatPref = btn.getAttribute('data-cat');
        document.querySelectorAll('#prompt-cat-seg .ios-seg-btn').forEach((b) =>
          b.classList.toggle('active', b === btn)
        );
        document.getElementById('input-custom-prompt').placeholder =
          PROMPT_PLACEHOLDERS[App.promptCatPref] || '';
      };
    });

    document.getElementById('btn-submit-prompt').onclick = () => {
      Sound.tap();
      const input = document.getElementById('input-custom-prompt');
      const text = input.value.trim();
      if (text.length < 3) {
        showToast('请输入至少 3 个字', 'WARN');
        input.focus();
        return;
      }
      const persist = !!document.getElementById('toggle-persist-prompt').checked;
      sendWs('SUBMIT_PROMPT', { category: App.promptCatPref, text, persist });
      input.value = '';
      closeSheet('modal-prompt');
    };

    document.getElementById('btn-reset-stats').onclick = () => {
      Sound.tap();
      sendWs('ROOM_COMMAND', { command: 'RESET_STATS' });
      closeSheet('modal-report');
    };

    document.getElementById('btn-leave-room').onclick = () => {
      Sound.tap();
      App.manualExit = true;
      clearTimeout(App.reconnectTimer);
      clearTimeout(App.connectTimeoutTimer);
      clearTimeout(App.wakeProbeTimer);
      stopPingLoop();
      stopHttpSyncLoop();
      clearSavedSession();
      if (App.ws) App.ws.close();
      App.roomCode = '';
      App.playerToken = null;
      App.lastSnapshotSeq = 0;
      App.availableGamesCache = [];
      switchScreen('entry');
    };

    document.querySelectorAll('[data-close-modal]').forEach((btn) => {
      btn.onclick = () => {
        Sound.tap();
        closeSheet(btn.getAttribute('data-close-modal'));
      };
    });

    document.addEventListener('visibilitychange', handleVisibilityChange);
    window.addEventListener('pageshow', resumeFromBackground);
    window.addEventListener('focus', resumeFromBackground);
    window.addEventListener('online', resumeFromBackground);

    if (urlRoom && urlRole === 'DISPLAY') {
      connectAndEnter('JOIN', { roomCode: urlRoom.trim(), nickname: 'DISPLAY', role: 'DISPLAY' });
      return;
    }

    const saved = loadSavedSession();
    if (saved && saved.roomCode && (!urlRoom || urlRoom.trim() === saved.roomCode)) {
      if (saved.role === 'PLAYER' && saved.playerToken) {
        connectAndEnter('RECONNECT', saved);
      }
    }
  }

  window.addEventListener('DOMContentLoaded', initBindings);
})();
