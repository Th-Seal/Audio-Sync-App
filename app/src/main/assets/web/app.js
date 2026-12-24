(() => {
  const params = new URLSearchParams(window.location.search);
  const token = params.get("token") || "";
  const initialRoomName = params.get("name") || "Sala AudioSync";

  const deviceId = getOrCreateDeviceId();
  const savedName = localStorage.getItem("audiosync_device_name") || suggestBrowserName();

  // DOM references
  const roomTitleEl = document.getElementById("roomTitle");
  const connPillEl = document.getElementById("connPill");
  const clockPillEl = document.getElementById("clockPill");
  const deviceNameInput = document.getElementById("deviceNameInput");
  const unlockAudioBtn = document.getElementById("unlockAudioBtn");
  const unlockHintEl = document.getElementById("unlockHint");
  const trackStatusPillEl = document.getElementById("trackStatusPill");
  const trackTitleEl = document.getElementById("trackTitle");
  const playbackStatusEl = document.getElementById("playbackStatus");
  const specialModeBannerEl = document.getElementById("specialModeBanner");
  const offsetValueLabelEl = document.getElementById("offsetValueLabel");
  const offsetSliderEl = document.getElementById("offsetSlider");
  const resetOffsetBtn = document.getElementById("resetOffsetBtn");
  const peerCountEl = document.getElementById("peerCount");
  const peerListEl = document.getElementById("peerList");

  roomTitleEl.textContent = initialRoomName;
  deviceNameInput.value = savedName;

  // Audio & Sync State
  let ws = null;
  let audioCtx = null;
  let masterGain = null;
  let audioUnlocked = false;
  let wakeLockSentinel = null;
  let sessionTerminated = false;

  let clockSeq = 0;
  let clockSamples = [];
  let clockOffsetMs = 0; // hostTimeMs = performance.now() + clockOffsetMs
  let clockSynced = false;
  let pingIntervalId = null;

  let currentTrack = null;
  let decodedTrackBuffer = null;
  let chirpBuffer = null;
  let dryPulseBuffer = null;
  let latestPeers = [];

  let manualOffsetMs = 0;
  let activeSoloDeviceId = null;
  let testPulseEnabled = false;
  let testPulseTimerId = null;
  let liveStreamAndroidOnlyMode = false;

  // Active playback tracking
  let activeSource = null;
  let isPlaying = false;
  let anchorHostTimeMs = 0;
  let anchorTrackPosMs = 0;
  let currentPlaybackRate = 1.0;
  let driftTimerId = null;

  function getOrCreateDeviceId() {
    let id = localStorage.getItem("audiosync_device_id");
    if (!id) {
      id = "web-" + Math.random().toString(36).slice(2, 10) + "-" + Date.now().toString(36);
      localStorage.setItem("audiosync_device_id", id);
    }
    return id;
  }

  function suggestBrowserName() {
    const ua = navigator.userAgent || "";
    if (/iPad/i.test(ua)) return "iPad Web";
    if (/iPhone/i.test(ua)) return "iPhone Web";
    if (/Android/i.test(ua)) return "Navegador Android";
    return "Invitado Web";
  }

  function hostNowMs() {
    return performance.now() + clockOffsetMs;
  }

  function setConnStatus(text, kind) {
    connPillEl.textContent = text;
    connPillEl.className = "pill " + kind;
  }

  function setTrackStatus(text, kind) {
    trackStatusPillEl.textContent = text;
    trackStatusPillEl.className = "pill " + kind;
  }

  function updateOffsetUi(offsetMs) {
    manualOffsetMs = Math.max(-300, Math.min(300, Math.round(offsetMs)));
    const sign = manualOffsetMs > 0 ? "+" : "";
    offsetValueLabelEl.textContent = `${sign}${manualOffsetMs} ms`;
    offsetSliderEl.value = String(manualOffsetMs);
  }

  function updateMasterGain() {
    if (!masterGain || !audioCtx) return;
    const mutedBySolo = activeSoloDeviceId !== null && activeSoloDeviceId !== deviceId;
    masterGain.gain.setTargetAtTime(mutedBySolo ? 0.0 : 1.0, audioCtx.currentTime, 0.01);
    updateBanner();
  }

  function updateBanner() {
    const parts = [];
    if (liveStreamAndroidOnlyMode) {
      parts.push("Modo Streaming en vivo activo en el Host: este modo es exclusivo para clientes Android.");
    }
    if (activeSoloDeviceId !== null) {
      parts.push(
        activeSoloDeviceId === deviceId
          ? "Modo Comparar activo: sonando junto al Host."
          : "Modo Comparar activo en otro dispositivo: silenciado temporalmente."
      );
    }
    if (testPulseEnabled) {
      parts.push("Modo Pulso Seco activo para calibración a oído.");
    }
    if (parts.length === 0) {
      specialModeBannerEl.classList.add("hidden");
      specialModeBannerEl.textContent = "";
    } else {
      specialModeBannerEl.textContent = parts.join(" ");
      specialModeBannerEl.classList.remove("hidden");
    }
  }

  async function unlockAudio() {
    if (!audioCtx) {
      const Ctx = window.AudioContext || window.webkitAudioContext;
      audioCtx = new Ctx({ sampleRate: 48000 });
      masterGain = audioCtx.createGain();
      masterGain.connect(audioCtx.destination);
      dryPulseBuffer = buildDryPulseBuffer(audioCtx);
    }
    if (audioCtx.state === "suspended") {
      await audioCtx.resume();
    }
    // Silent 1-sample unlock for iOS/Android autoplay policies
    const buf = audioCtx.createBuffer(1, 1, audioCtx.sampleRate);
    const src = audioCtx.createBufferSource();
    src.buffer = buf;
    src.connect(masterGain);
    src.start(0);

    audioUnlocked = true;
    unlockAudioBtn.textContent = "Audio Activado";
    unlockAudioBtn.classList.add("unlocked");
    unlockHintEl.textContent = "Este navegador ya puede emitir pulsos y música sincronizada.";

    if ("wakeLock" in navigator && !wakeLockSentinel) {
      navigator.wakeLock.request("screen").then((s) => {
        wakeLockSentinel = s;
      }).catch(() => {});
    }

    await preloadChirp();
    if (currentTrack && !decodedTrackBuffer) {
      await preloadTrack(currentTrack, `/api/tracks/${encodeURIComponent(currentTrack.trackId)}`);
    }
  }

  function buildDryPulseBuffer(ctx) {
    const sr = ctx.sampleRate;
    const count = Math.floor(sr * 0.018);
    const buf = ctx.createBuffer(1, count, sr);
    const ch = buf.getChannelData(0);
    for (let i = 0; i < count; i++) {
      const t = i / sr;
      const env = Math.exp(-t * 280);
      ch[i] = (0.65 * Math.sin(2 * Math.PI * 1850 * t) + 0.35 * Math.sin(2 * Math.PI * 3200 * t)) * env * 0.9;
    }
    return buf;
  }

  async function preloadChirp() {
    if (!audioUnlocked || !audioCtx || chirpBuffer) return;
    try {
      const resp = await fetch(`/api/chirp.wav?token=${encodeURIComponent(token)}`);
      if (!resp.ok) return;
      const ab = await resp.arrayBuffer();
      chirpBuffer = await audioCtx.decodeAudioData(ab);
    } catch (_) {}
  }

  async function preloadTrack(track, downloadPath) {
    currentTrack = track;
    decodedTrackBuffer = null;
    trackTitleEl.textContent = track.title || "Pista seleccionada";

    if (!audioUnlocked || !audioCtx) {
      setTrackStatus("Toca Activar Audio", "pill-warn");
      return;
    }

    setTrackStatus("Pre-cargando...", "pill-warn");
    try {
      const url = `${downloadPath}?token=${encodeURIComponent(token)}`;
      const resp = await fetch(url);
      if (!resp.ok) throw new Error("HTTP " + resp.status);
      const ab = await resp.arrayBuffer();
      decodedTrackBuffer = await audioCtx.decodeAudioData(ab);
      setTrackStatus("Listo", "pill-ok");
      sendMessage({
        type: "client_track_ready",
        deviceId,
        trackId: track.trackId,
        ready: true,
        errorMessage: null
      });
    } catch (err) {
      setTrackStatus("Error al cargar", "pill-err");
      sendMessage({
        type: "client_track_ready",
        deviceId,
        trackId: track.trackId,
        ready: false,
        errorMessage: String(err)
      });
    }
  }

  function stopTrackPlayback() {
    if (driftTimerId) {
      clearInterval(driftTimerId);
      driftTimerId = null;
    }
    if (activeSource) {
      try { activeSource.stop(); } catch (_) {}
      try { activeSource.disconnect(); } catch (_) {}
      activeSource = null;
    }
    isPlaying = false;
    currentPlaybackRate = 1.0;
    playbackStatusEl.textContent = "En pausa";
  }

  function scheduleTrackAt(trackPosMs, targetHostTimeMs) {
    if (!audioUnlocked || !audioCtx || !decodedTrackBuffer || testPulseEnabled) return;
    stopTrackPlayback();

    const effectiveHostStartMs = targetHostTimeMs + manualOffsetMs;
    const delayMs = effectiveHostStartMs - hostNowMs();

    let startWhenCtx = audioCtx.currentTime;
    let startOffsetSec = Math.max(0, trackPosMs / 1000);

    if (delayMs >= 0) {
      startWhenCtx += delayMs / 1000;
    } else {
      startOffsetSec += (-delayMs) / 1000;
    }

    if (startOffsetSec >= decodedTrackBuffer.duration) {
      playbackStatusEl.textContent = "Pista finalizada";
      return;
    }

    const src = audioCtx.createBufferSource();
    src.buffer = decodedTrackBuffer;
    src.playbackRate.value = 1.0;

    // Micro fade-in 10 ms to eliminate click on jumps
    const fadeGain = audioCtx.createGain();
    fadeGain.gain.setValueAtTime(0.0, startWhenCtx);
    fadeGain.gain.linearRampToValueAtTime(1.0, startWhenCtx + 0.01);
    src.connect(fadeGain);
    fadeGain.connect(masterGain);

    src.start(startWhenCtx, startOffsetSec);
    activeSource = src;
    isPlaying = true;
    anchorHostTimeMs = targetHostTimeMs;
    anchorTrackPosMs = trackPosMs;
    currentPlaybackRate = 1.0;
    playbackStatusEl.textContent = "Reproduciendo en sincronía";

    driftTimerId = setInterval(checkDriftAndConverge, 250);
  }

  function expectedTrackPosMsAtHost(hostTimeMs) {
    return anchorTrackPosMs + (hostTimeMs - anchorHostTimeMs);
  }

  function checkDriftAndConverge() {
    if (!isPlaying || !activeSource || !audioCtx || testPulseEnabled) return;
    // Target logical track position accounting for manual offset
    const logicalHostMs = hostNowMs() - manualOffsetMs;
    const expectedPosMs = expectedTrackPosMsAtHost(logicalHostMs);
    const actualPosMs = anchorTrackPosMs + (hostNowMs() - manualOffsetMs - anchorHostTimeMs) * currentPlaybackRate;
    const errorMs = expectedPosMs - actualPosMs;
    const absErr = Math.abs(errorMs);

    if (absErr <= 3) {
      if (currentPlaybackRate !== 1.0) {
        currentPlaybackRate = 1.0;
        activeSource.playbackRate.setValueAtTime(1.0, audioCtx.currentTime);
      }
    } else if (absErr <= 20) {
      const rate = errorMs > 0 ? 1.015 : 0.985;
      if (currentPlaybackRate !== rate) {
        currentPlaybackRate = rate;
        activeSource.playbackRate.setValueAtTime(rate, audioCtx.currentTime);
      }
    } else {
      const nowHost = hostNowMs();
      const targetPos = Math.max(0, expectedTrackPosMsAtHost(nowHost - manualOffsetMs));
      scheduleTrackAt(targetPos, nowHost + 60 - manualOffsetMs);
    }
  }

  function applyOffsetLive(newOffsetMs, sendToHost) {
    const prevOffset = manualOffsetMs;
    updateOffsetUi(newOffsetMs);
    const delta = manualOffsetMs - prevOffset;

    if (isPlaying && !testPulseEnabled && decodedTrackBuffer) {
      if (Math.abs(delta) > 20) {
        const nowHost = hostNowMs();
        const nextPos = Math.max(0, expectedTrackPosMsAtHost(nowHost - manualOffsetMs));
        scheduleTrackAt(nextPos, nowHost + 40 - manualOffsetMs);
      } else if (Math.abs(delta) > 0 && activeSource && audioCtx) {
        const nudgeRate = delta > 0 ? 0.985 : 1.015;
        currentPlaybackRate = nudgeRate;
        activeSource.playbackRate.setValueAtTime(nudgeRate, audioCtx.currentTime);
        setTimeout(() => {
          if (activeSource && audioCtx) {
            currentPlaybackRate = 1.0;
            activeSource.playbackRate.setValueAtTime(1.0, audioCtx.currentTime);
          }
        }, Math.min(450, Math.abs(delta) * 45));
      }
    }

    if (sendToHost) {
      sendMessage({
        type: "offset_update",
        deviceId,
        offsetMs: manualOffsetMs,
        source: "manual"
      });
    }
  }

  async function scheduleChirpSlot(slotHostTimeMs) {
    if (!audioUnlocked || !audioCtx) return;
    await preloadChirp();
    if (!chirpBuffer) return;
    const delayMs = slotHostTimeMs - hostNowMs();
    if (delayMs < -50) return;
    const when = audioCtx.currentTime + Math.max(0, delayMs / 1000);
    const src = audioCtx.createBufferSource();
    src.buffer = chirpBuffer;
    src.connect(audioCtx.destination);
    src.start(when);
  }

  function stopTestPulseLoop() {
    if (testPulseTimerId) {
      clearInterval(testPulseTimerId);
      testPulseTimerId = null;
    }
  }

  function startTestPulseLoop(startHostTimeMs, intervalMs) {
    stopTestPulseLoop();
    if (!audioUnlocked || !audioCtx || !dryPulseBuffer) return;
    stopTrackPlayback();
    let nextBeatHostMs = startHostTimeMs;
    const step = Math.max(300, intervalMs || 1000);

    const scheduleAhead = () => {
      if (!testPulseEnabled || !audioCtx || !dryPulseBuffer) return;
      const nowH = hostNowMs();
      while (nextBeatHostMs < nowH + 150) {
        nextBeatHostMs += step;
      }
      while (nextBeatHostMs < nowH + 800) {
        const effectiveHostMs = nextBeatHostMs + manualOffsetMs;
        const when = audioCtx.currentTime + Math.max(0, (effectiveHostMs - hostNowMs()) / 1000);
        const src = audioCtx.createBufferSource();
        src.buffer = dryPulseBuffer;
        src.connect(masterGain);
        src.start(when);
        nextBeatHostMs += step;
      }
    };
    scheduleAhead();
    testPulseTimerId = setInterval(scheduleAhead, 200);
  }

  function processClockPong(msg) {
    const t4 = performance.now();
    const rtt = Math.max(0, (t4 - msg.t1ClientMs) - (msg.t3HostMs - msg.t2HostMs));
    const offset = ((msg.t2HostMs - msg.t1ClientMs) + (msg.t3HostMs - t4)) / 2.0;

    clockSamples.push({ rtt, offset });
    if (clockSamples.length > 24) clockSamples.shift();

    const sortedByRtt = [...clockSamples].sort((a, b) => a.rtt - b.rtt);
    const bestCount = Math.max(1, Math.ceil(sortedByRtt.length / 4));
    const best = sortedByRtt.slice(0, bestCount);
    const bestMedianOffset = best.reduce((acc, s) => acc + s.offset, 0) / best.length;
    const minRtt = best[0].rtt;

    if (!clockSynced) {
      clockOffsetMs = bestMedianOffset;
      clockSynced = true;
    } else if (rtt <= Math.max(minRtt * 2.5, minRtt + 12.0)) {
      clockOffsetMs = clockOffsetMs * 0.8 + bestMedianOffset * 0.2;
    }
    clockPillEl.textContent = `Reloj OK (${minRtt.toFixed(1)} ms RTT)`;
    clockPillEl.className = "pill pill-ok";
  }

  function sendClockPing() {
    sendMessage({
      type: "clock_ping",
      seq: ++clockSeq,
      t1ClientMs: performance.now()
    });
  }

  function runInitialClockBurst() {
    let sent = 0;
    const burst = setInterval(() => {
      sendClockPing();
      sent++;
      if (sent >= 12) clearInterval(burst);
    }, 60);
    if (pingIntervalId) clearInterval(pingIntervalId);
    pingIntervalId = setInterval(sendClockPing, 2000);
  }

  function sendMessage(obj) {
    if (ws && ws.readyState === WebSocket.OPEN) {
      ws.send(JSON.stringify(obj));
    }
  }

  function renderRoster(peers) {
    latestPeers = Array.isArray(peers) ? peers : [];
    peerCountEl.textContent = String(latestPeers.length);
    peerListEl.innerHTML = "";
    for (const p of latestPeers) {
      const li = document.createElement("li");
      li.className = "peer-item";
      const left = document.createElement("div");
      const title = document.createElement("div");
      title.textContent = p.displayName + (p.deviceId === deviceId ? " (Este equipo)" : "");
      const meta = document.createElement("div");
      meta.className = "peer-meta";
      meta.textContent = `${p.clientType} • ${p.status}`;
      left.appendChild(title);
      left.appendChild(meta);

      const right = document.createElement("span");
      right.className = "offset-value";
      const sign = p.manualOffsetMs > 0 ? "+" : "";
      right.textContent = `${sign}${p.manualOffsetMs} ms`;
      li.appendChild(left);
      li.appendChild(right);
      peerListEl.appendChild(li);
    }
  }

  function connectWebSocket() {
    if (!token) {
      setConnStatus("Token faltante", "pill-err");
      return;
    }
    const proto = window.location.protocol === "https:" ? "wss:" : "ws:";
    const displayName = deviceNameInput.value.trim() || "Invitado Web";
    localStorage.setItem("audiosync_device_name", displayName);

    const wsUrl = `${proto}//${window.location.host}/ws?token=${encodeURIComponent(token)}&deviceId=${encodeURIComponent(deviceId)}&name=${encodeURIComponent(displayName)}&clientType=WEB`;
    setConnStatus("Conectando...", "pill-warn");
    ws = new WebSocket(wsUrl);

    ws.onopen = () => {
      setConnStatus("Conectado", "pill-ok");
      runInitialClockBurst();
    };

    ws.onmessage = async (event) => {
      if (typeof event.data !== "string") {
        return;
      }
      let msg;
      try {
        msg = JSON.parse(event.data);
      } catch (_) {
        return;
      }
      switch (msg.type) {
        case "welcome":
          roomTitleEl.textContent = msg.roomName || initialRoomName;
          updateOffsetUi(msg.restoredOffsetMs || 0);
          activeSoloDeviceId = msg.activeSoloDeviceId ?? null;
          testPulseEnabled = Boolean(msg.testPulseEnabled);
          liveStreamAndroidOnlyMode = Boolean(msg.liveStreamActive);
          updateMasterGain();
          updateBanner();
          renderRoster(msg.peers || []);
          if (msg.currentTrack) {
            await preloadTrack(msg.currentTrack, `/api/tracks/${encodeURIComponent(msg.currentTrack.trackId)}`);
          }
          break;
        case "stream_mode_state":
          liveStreamAndroidOnlyMode = msg.mode === "CHUNKED_STREAM";
          if (liveStreamAndroidOnlyMode) {
            stopTrackPlayback();
            setTrackStatus("Solo Android", "pill-warn");
            playbackStatusEl.textContent = "El Host está en modo Streaming en vivo (solo clientes Android).";
          }
          updateBanner();
          break;
        case "start_live_stream":
          liveStreamAndroidOnlyMode = true;
          stopTrackPlayback();
          setTrackStatus("Solo Android", "pill-warn");
          playbackStatusEl.textContent = "Transmisión en vivo activa (solo clientes Android).";
          updateBanner();
          break;
        case "stop_live_stream":
          liveStreamAndroidOnlyMode = false;
          setTrackStatus("En espera", "pill-idle");
          playbackStatusEl.textContent = msg.reason || "Transmisión en vivo detenida.";
          updateBanner();
          break;
        case "peer_roster":
          renderRoster(msg.peers || []);
          break;
        case "clock_pong":
          processClockPong(msg);
          break;
        case "track_selected":
          stopTrackPlayback();
          await preloadTrack(msg.track, msg.downloadPath);
          break;
        case "play_at":
          if (currentTrack && msg.trackId === currentTrack.trackId) {
            scheduleTrackAt(msg.trackPositionMs, msg.targetHostTimeMs);
          }
          break;
        case "pause":
          stopTrackPlayback();
          break;
        case "seek":
          if (msg.resumePlayback) {
            scheduleTrackAt(msg.trackPositionMs, msg.targetHostTimeMs);
          } else {
            stopTrackPlayback();
          }
          break;
        case "calibration_plan": {
          const mySlot = (msg.slots || []).find((s) => s.deviceId === deviceId);
          if (mySlot) {
            scheduleChirpSlot(mySlot.scheduledHostTimeMs);
          }
          break;
        }
        case "offset_update":
          if (msg.deviceId) {
            latestPeers = latestPeers.map((p) =>
              p.deviceId === msg.deviceId ? { ...p, manualOffsetMs: msg.offsetMs } : p
            );
            renderRoster(latestPeers);
          }
          if (msg.deviceId === deviceId) {
            applyOffsetLive(msg.offsetMs, false);
          }
          break;
        case "solo_compare":
          activeSoloDeviceId = msg.targetDeviceId ?? null;
          updateMasterGain();
          break;
        case "test_pulse_mode":
          testPulseEnabled = Boolean(msg.enabled);
          updateBanner();
          if (testPulseEnabled) {
            startTestPulseLoop(msg.startHostTimeMs, msg.intervalMs);
          } else {
            stopTestPulseLoop();
          }
          break;
        case "peer_kicked":
          if (msg.deviceId === deviceId) {
            sessionTerminated = true;
            stopTrackPlayback();
            stopTestPulseLoop();
            setConnStatus("Desconectado por el Host", "pill-err");
          }
          break;
        case "session_closed":
          sessionTerminated = true;
          stopTrackPlayback();
          stopTestPulseLoop();
          setConnStatus("Sala cerrada", "pill-err");
          playbackStatusEl.textContent = msg.reason || "El Host cerró la sala.";
          break;
      }
    };

    ws.onclose = () => {
      if (pingIntervalId) {
        clearInterval(pingIntervalId);
        pingIntervalId = null;
      }
      if (!sessionTerminated) {
        setConnStatus("Reconectando...", "pill-warn");
        setTimeout(connectWebSocket, 1500);
      }
    };
  }

  // Event bindings
  unlockAudioBtn.addEventListener("click", () => {
    unlockAudio().catch(() => {
      setTrackStatus("Error de AudioContext", "pill-err");
    });
  });

  document.querySelectorAll("[data-delta]").forEach((btn) => {
    btn.addEventListener("click", () => {
      const delta = Number(btn.getAttribute("data-delta") || "0");
      applyOffsetLive(manualOffsetMs + delta, true);
    });
  });

  offsetSliderEl.addEventListener("input", () => {
    applyOffsetLive(Number(offsetSliderEl.value), true);
  });

  resetOffsetBtn.addEventListener("click", () => {
    applyOffsetLive(0, true);
  });

  deviceNameInput.addEventListener("change", () => {
    const newName = deviceNameInput.value.trim() || "Invitado Web";
    localStorage.setItem("audiosync_device_name", newName);
    if (ws && ws.readyState === WebSocket.OPEN) {
      sendMessage({
        type: "hello",
        deviceId,
        displayName: newName,
        clientType: "WEB"
      });
    }
  });

  connectWebSocket();
})();
