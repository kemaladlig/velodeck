(() => {
  const tabs = Array.from(document.querySelectorAll('[role="tab"]'));
  const panels = Array.from(document.querySelectorAll('[role="tabpanel"]'));

  function selectTab(targetTab, focusTab = false) {
    for (const tab of tabs) {
      const selected = tab === targetTab;
      tab.setAttribute("aria-selected", String(selected));
      tab.tabIndex = selected ? 0 : -1;
    }
    for (const panel of panels) {
      const match = panel.getAttribute("aria-labelledby") === targetTab.id;
      panel.hidden = !match;
      if (match) {
        panel.tabIndex = 0;
      } else {
        panel.removeAttribute("tabindex");
      }
    }
    if (focusTab) {
      targetTab.focus();
    }
    if (targetTab.id === "tab-phone-files" && phoneConnected && !phoneFsLoadedForConn) {
      loadPhoneFiles(phoneFsPath || "");
    }
    if (targetTab.id === "tab-touchpad") {
      loadAudioMixer();
    }
    if (targetTab.id === "tab-camera") {
      loadPcMediaOutputs();
    }
    if (targetTab.id === "tab-music") {
      loadMusicStatus();
    }
  }

  for (const tab of tabs) {
    tab.addEventListener("click", () => selectTab(tab));
    tab.addEventListener("keydown", (event) => {
      const idx = tabs.indexOf(tab);
      if (event.key === "ArrowRight") {
        event.preventDefault();
        selectTab(tabs[(idx + 1) % tabs.length], true);
      } else if (event.key === "ArrowLeft") {
        event.preventDefault();
        selectTab(tabs[(idx - 1 + tabs.length) % tabs.length], true);
      }
    });
  }

  const els = {
    pcHostLabel: document.getElementById("pc-host-label"),
    appVersionPill: document.getElementById("app-version-pill"),
    btnCheckUpdate: document.getElementById("btn-check-update"),
    updateBanner: document.getElementById("update-banner"),
    updateBannerText: document.getElementById("update-banner-text"),
    btnApplyPcUpdate: document.getElementById("btn-apply-pc-update"),
    linkReleaseNotes: document.getElementById("link-release-notes"),
    btnDismissUpdate: document.getElementById("btn-dismiss-update"),
    connPill: document.getElementById("conn-pill"),
    connText: document.getElementById("conn-text"),
    connectionGrid: document.getElementById("connection-grid"),
    pairingOptions: document.getElementById("pairing-options"),
    pairingTitle: document.getElementById("pairing-title"),
    adbOptions: document.getElementById("adb-options"),
    pingPill: document.getElementById("ping-pill"),
    pingText: document.getElementById("ping-text"),
    qrImg: document.getElementById("qr-img"),
    pinValue: document.getElementById("pin-value"),
    lanAddr: document.getElementById("lan-addr"),
    modeBadge: document.getElementById("mode-badge"),
    sessDevice: document.getElementById("sess-device"),
    sessTransport: document.getElementById("sess-transport"),
    sessMode: document.getElementById("sess-mode"),
    sessPing: document.getElementById("sess-ping"),
    adbDeviceList: document.getElementById("adb-device-list"),
    adbFeedback: document.getElementById("adb-feedback"),
    btnAdbApk: document.getElementById("btn-adb-apk"),
    btnAdbTools: document.getElementById("btn-adb-tools"),
    pairedDeviceList: document.getElementById("paired-device-list"),
    btnRevokeAll: document.getElementById("btn-revoke-all"),
    toggleAutostart: document.getElementById("toggle-autostart"),
    toggleAutostartAdmin: document.getElementById("toggle-autostart-admin"),
    autostartFeedback: document.getElementById("autostart-feedback"),
    uacHelperBadge: document.getElementById("uac-helper-badge"),
    btnUacInstall: document.getElementById("btn-uac-install"),
    btnUacUninstall: document.getElementById("btn-uac-uninstall"),
    uacHelperFeedback: document.getElementById("uac-helper-feedback"),
    vigemBadge: document.getElementById("vigem-badge"),
    vigemNote: document.getElementById("vigem-note"),
    btnPadConnect: document.getElementById("btn-pad-connect"),
    btnPadDisconnect: document.getElementById("btn-pad-disconnect"),
    padLinkNote: document.getElementById("pad-link-note"),
    labelPedalBrake: document.getElementById("label-pedal-brake"),
    labelPedalThrottle: document.getElementById("label-pedal-throttle"),
    raceDriverBtns: Array.from(document.querySelectorAll("[data-race-driver]")),
    vjoyActionBox: document.getElementById("vjoy-action-box"),
    btnVjoyConfigure: document.getElementById("btn-vjoy-configure"),
    vjoyFeedback: document.getElementById("vjoy-feedback"),
    forzaBindHelper: document.getElementById("forza-bind-helper"),
    testAxisBtns: Array.from(document.querySelectorAll("[data-test-axis]")),
    bindHelperStatus: document.getElementById("bind-helper-status"),
    wheelRotor: document.getElementById("wheel-rotor"),
    steerDeg: document.getElementById("steer-deg"),
    barBrake: document.getElementById("bar-brake"),
    valBrake: document.getElementById("val-brake"),
    barThrottle: document.getElementById("bar-throttle"),
    valThrottle: document.getElementById("val-throttle"),
    stickLeft: document.getElementById("stick-left"),
    stickRight: document.getElementById("stick-right"),
    btnMatrixItems: Array.from(document.querySelectorAll("#btn-matrix [data-bit]")),
    sliderMouse: document.getElementById("slider-mouse"),
    labelMouse: document.getElementById("label-mouse"),
    sliderScroll: document.getElementById("slider-scroll"),
    labelScroll: document.getElementById("label-scroll"),
    inputBadge: document.getElementById("input-badge"),
    inputError: document.getElementById("input-error"),
    adminRelaunchRow: document.getElementById("admin-relaunch-row"),
    btnRelaunchAdmin: document.getElementById("btn-relaunch-admin"),
    camBadge: document.getElementById("cam-badge"),
    camRes: document.getElementById("cam-res"),
    camFps: document.getElementById("cam-fps"),
    camKbps: document.getElementById("cam-kbps"),
    camFrames: document.getElementById("cam-frames"),
    camError: document.getElementById("cam-error"),
    toggleCamPreview: document.getElementById("toggle-cam-preview"),
    camPreviewImg: document.getElementById("cam-preview-img"),
    camPreviewEmpty: document.getElementById("cam-preview-empty"),
    mediaLiveBanner: document.getElementById("media-live-banner"),
    mediaLiveText: document.getElementById("media-live-text"),
    btnMediaStopGlobal: document.getElementById("btn-media-stop-global"),
    pcMediaBadge: document.getElementById("pc-media-badge"),
    togglePcMediaAllow: document.getElementById("toggle-pc-media-allow"),
    pcMediaCamStatus: document.getElementById("pc-media-cam-status"),
    pcMediaMicStatus: document.getElementById("pc-media-mic-status"),
    pcMediaPhoneMicStatus: document.getElementById("pc-media-phonemic-status"),
    btnPcMediaStop: document.getElementById("btn-pc-media-stop"),
    selectPhoneMicOutput: document.getElementById("select-phone-mic-output"),
    racePresetBadge: document.getElementById("race-preset-badge"),
    presetBtns: Array.from(document.querySelectorAll("[data-preset]")),
    customPresetRow: document.getElementById("custom-preset-row"),
    inputPresetName: document.getElementById("input-preset-name"),
    btnPresetSave: document.getElementById("btn-preset-save"),
    btnPresetUpdate: document.getElementById("btn-preset-update"),
    btnPresetDelete: document.getElementById("btn-preset-delete"),
    btnPresetExport: document.getElementById("btn-preset-export"),
    btnPresetImport: document.getElementById("btn-preset-import"),
    presetImportBox: document.getElementById("preset-import-box"),
    inputPresetJson: document.getElementById("input-preset-json"),
    btnPresetImportApply: document.getElementById("btn-preset-import-apply"),
    presetFeedback: document.getElementById("preset-feedback"),
    toggleTelemetry: document.getElementById("toggle-telemetry"),
    telemetryStatusText: document.getElementById("telemetry-status-text"),
    curveModeBtns: Array.from(document.querySelectorAll("[data-curve-mode]")),
    curveTemplateBtns: Array.from(document.querySelectorAll("[data-curve-template]")),
    btnCurveReset: document.getElementById("btn-curve-reset"),
    curveReadout: document.getElementById("curve-readout"),
    curveSvg: document.getElementById("curve-editor-svg"),
    curveGrid: document.getElementById("curve-grid"),
    curveDeadzone: document.getElementById("curve-deadzone"),
    curvePath: document.getElementById("curve-path"),
    curveLiveDot: document.getElementById("curve-live-dot"),
    curveGhostHandles: document.getElementById("curve-ghost-handles"),
    curveHandles: [0, 1, 2, 3].map((i) => document.getElementById(`curve-handle-${i}`)),
    pedalModeBtns: Array.from(document.querySelectorAll("[data-pedal-mode]")),
    pedalStepsBlock: document.getElementById("pedal-steps-block"),
    pedalStepsChips: document.getElementById("pedal-steps-chips"),
    inputPedalStep: document.getElementById("input-pedal-step"),
    btnPedalStepAdd: document.getElementById("btn-pedal-step-add"),
    pedalPresetBtns: Array.from(document.querySelectorAll("[data-pedal-preset]")),
    mixerStatusBadge: document.getElementById("mixer-status-badge"),
    btnMixerRefresh: document.getElementById("btn-mixer-refresh"),
    mixerList: document.getElementById("mixer-list"),
    tabTouchpad: document.getElementById("tab-touchpad"),
    raceLayoutBtns: Array.from(document.querySelectorAll("[data-race-layout]")),
    sliderRaceSens: document.getElementById("slider-race-sens"),
    labelRaceSens: document.getElementById("label-race-sens"),
    sliderRaceAngle: document.getElementById("slider-race-angle"),
    labelRaceAngle: document.getElementById("label-race-angle"),
    sliderRaceDeadzone: document.getElementById("slider-race-deadzone"),
    labelRaceDeadzone: document.getElementById("label-race-deadzone"),
    sliderRaceLinearity: document.getElementById("slider-race-linearity"),
    labelRaceLinearity: document.getElementById("label-race-linearity"),
    sliderRaceSmoothing: document.getElementById("slider-race-smoothing"),
    labelRaceSmoothing: document.getElementById("label-race-smoothing"),
    toggleRaceInvert: document.getElementById("toggle-race-invert"),
    tabPhoneFiles: document.getElementById("tab-phone-files"),
    phoneDropzone: document.getElementById("phone-files-dropzone"),
    phoneFsBadge: document.getElementById("phone-fs-badge"),
    btnPhoneRefresh: document.getElementById("btn-phone-refresh"),
    btnPhoneUpload: document.getElementById("btn-phone-upload"),
    inputPhoneUpload: document.getElementById("input-phone-upload"),
    btnPhoneOpenDl: document.getElementById("btn-phone-open-dl"),
    btnPhoneUp: document.getElementById("btn-phone-up"),
    phoneRoots: document.getElementById("phone-roots"),
    inputPhoneFilter: document.getElementById("input-phone-filter"),
    phonePath: document.getElementById("phone-path"),
    phoneTransferBox: document.getElementById("phone-transfer-box"),
    phoneTransferLabel: document.getElementById("phone-transfer-label"),
    phoneTransferPct: document.getElementById("phone-transfer-pct"),
    phoneTransferProgress: document.getElementById("phone-transfer-progress"),
    phoneFilesFeedback: document.getElementById("phone-files-feedback"),
    btnPhoneOpenLast: document.getElementById("btn-phone-open-last"),
    phonePermBox: document.getElementById("phone-perm-box"),
    btnPhonePermRetry: document.getElementById("btn-phone-perm-retry"),
    phoneFileList: document.getElementById("phone-file-list"),
    tabMusic: document.getElementById("tab-music"),
    musicYtdlpBadge: document.getElementById("music-ytdlp-badge"),
    musicFfmpegBadge: document.getElementById("music-ffmpeg-badge"),
    btnMusicNew: document.getElementById("btn-music-new"),
    btnMusicToggleTrack: document.getElementById("btn-music-toggle-track"),
    btnMusicToggleSettings: document.getElementById("btn-music-toggle-settings"),
    btnMusicCloseSettings: document.getElementById("btn-music-close-settings"),
    musicActiveMeta: document.getElementById("music-active-meta"),
    musicActiveSummary: document.getElementById("music-active-summary"),
    musicTrackDrawer: document.getElementById("music-track-drawer"),
    musicSettingsDrawer: document.getElementById("music-settings-drawer"),
    musicProfileList: document.getElementById("music-profile-list"),
    musicFormTitle: document.getElementById("music-form-title"),
    btnMusicDelete: document.getElementById("btn-music-delete"),
    inputMusicName: document.getElementById("input-music-name"),
    inputMusicUrl: document.getElementById("input-music-url"),
    inputMusicLocalDir: document.getElementById("input-music-local-dir"),
    btnMusicOpenDir: document.getElementById("btn-music-open-dir"),
    musicDirChips: document.getElementById("music-dir-chips"),
    inputMusicPhoneDir: document.getElementById("input-music-phone-dir"),
    selectMusicFormat: document.getElementById("select-music-format"),
    toggleMusicOrder: document.getElementById("toggle-music-order"),
    toggleMusicM3u8: document.getElementById("toggle-music-m3u8"),
    btnMusicSave: document.getElementById("btn-music-save"),
    musicFormFeedback: document.getElementById("music-form-feedback"),
    inputMusicTrackUrl: document.getElementById("input-music-track-url"),
    btnMusicAddTrack: document.getElementById("btn-music-add-track"),
    musicTrackFeedback: document.getElementById("music-track-feedback"),
    musicPhoneBadge: document.getElementById("music-phone-badge"),
    toggleMusicSkipRenamed: document.getElementById("toggle-music-skip-renamed"),
    btnMusicPhonePreview: document.getElementById("btn-music-phone-preview"),
    btnMusicPhonePush: document.getElementById("btn-music-phone-push"),
    musicPhoneSummary: document.getElementById("music-phone-summary"),
    musicPhoneFeedback: document.getElementById("music-phone-feedback"),
    musicJobBadge: document.getElementById("music-job-badge"),
    musicStep1Desc: document.getElementById("music-step1-desc"),
    musicStep2Desc: document.getElementById("music-step2-desc"),
    btnMusicScan: document.getElementById("btn-music-scan"),
    btnMusicSync: document.getElementById("btn-music-sync"),
    btnMusicReorder: document.getElementById("btn-music-reorder"),
    btnMusicCancel: document.getElementById("btn-music-cancel"),
    musicProgressBox: document.getElementById("music-progress-box"),
    musicProgressLabel: document.getElementById("music-progress-label"),
    musicProgressPct: document.getElementById("music-progress-pct"),
    musicProgressBar: document.getElementById("music-progress-bar"),
    musicSubProgress: document.getElementById("music-sub-progress"),
    musicTrackStage: document.getElementById("music-track-stage"),
    musicTrackPct: document.getElementById("music-track-pct"),
    musicTrackBar: document.getElementById("music-track-bar"),
    musicJobFeedback: document.getElementById("music-job-feedback"),
    musicTracksDetails: document.getElementById("music-tracks-details"),
    musicTracksBadge: document.getElementById("music-tracks-badge"),
    musicLogsDetails: document.getElementById("music-logs-details"),
    musicFilterBtns: Array.from(document.querySelectorAll("[data-music-filter]")),
    musicTrackList: document.getElementById("music-track-list"),
    musicLogPre: document.getElementById("music-log-pre"),
  };

  const MODE_LABELS = {
    home: "Home",
    race: "Wheel",
    gamepad: "Gamepad",
    custom_pad: "Custom Controller",
    touchpad: "Touchpad",
    camera: "Virtual Camera",
    screen: "Remote Screen",
    files: "Files",
    macros: "Macro Deck",
    monitor: "System Monitor",
    mixer: "Volume Mixer",
  };

  const PRESET_LABELS = {
    forza_race: "Forza Race",
    forza_drift: "Forza Drift",
    forza_highway: "Forza Speed",
    arcade: "Arcade / Crew",
    ets2: "Sim / ETS 2",
    custom: "Custom",
  };

  const RACE_PRESETS = {
    forza_race: { sensitivity: 1.0, max_angle: 55, deadzone: 0.03, linearity: 1.35, smoothing: 0.25, pedal_mode: "analog_up", layout: "forza", custom_curve_enabled: false, custom_curve: [0.25, 0.5, 0.75, 1.0] },
    forza_drift: { sensitivity: 1.25, max_angle: 45, deadzone: 0.02, linearity: 1.05, smoothing: 0.14, pedal_mode: "analog_up", layout: "forza", custom_curve_enabled: false, custom_curve: [0.25, 0.5, 0.75, 1.0] },
    forza_highway: { sensitivity: 0.85, max_angle: 65, deadzone: 0.04, linearity: 1.65, smoothing: 0.34, pedal_mode: "analog_up", layout: "forza", custom_curve_enabled: false, custom_curve: [0.25, 0.5, 0.75, 1.0] },
    arcade: { sensitivity: 1.15, max_angle: 45, deadzone: 0.04, linearity: 1.15, smoothing: 0.20, pedal_mode: "digital", layout: "classic", custom_curve_enabled: false, custom_curve: [0.25, 0.5, 0.75, 1.0] },
    ets2: { sensitivity: 0.90, max_angle: 85, deadzone: 0.03, linearity: 1.75, smoothing: 0.36, pedal_mode: "analog_up", layout: "classic", custom_curve_enabled: false, custom_curve: [0.25, 0.5, 0.75, 1.0] },
  };

  const CURVE_TEMPLATES = {
    linear: [0.25, 0.50, 0.75, 1.00],
    precision: [0.12, 0.34, 0.68, 1.00],
    drift: [0.38, 0.68, 0.88, 1.00],
    highway: [0.08, 0.24, 0.56, 0.92],
  };

  const DEFAULT_CUSTOM_CURVE = [0.25, 0.50, 0.75, 1.00];

  const supportsAccentColor = CSS.supports("accent-color", "auto");
  let previewTimer = null;
  let lastPin = "";
  let lastPairedSignature = "";
  let phoneConnected = false;
  let phoneFsLoadedForConn = false;
  let phoneFsPath = "";
  let phoneFsParent = "";
  let phoneFsRoots = [];
  let phoneFsEntries = [];
  let lastPulledPath = "";
  let currentMaxAngle = 55;
  let currentRacePreset = "forza_race";
  let currentPedalMode = "analog_up";
  let currentPedalSteps = [25, 50, 100];
  let currentRaceLayout = "forza";
  let mixerDraggingId = null;
  let mixerTimer = null;
  let currentCustomCurveEnabled = false;
  let currentCustomCurve = [...DEFAULT_CUSTOM_CURVE];
  let customRacePresets = [];
  let lastCustomPresetsSig = "";
  let liveSteerNormalized = 0;
  let activeDragHandle = -1;
  let raceSyncLockUntil = 0;
  let vjoyConfigureBusy = false;
  let bindHelperErrorText = "";
  let pendingPcUpdateUrl = "";
  let pendingPcChecksumsUrl = "";

  function sanitizePedalSteps(raw) {
    if (!Array.isArray(raw)) return [25, 50, 100];
    const set = new Set();
    for (const item of raw) {
      const n = Math.round(Number(item));
      if (Number.isFinite(n) && n >= 5 && n <= 100) {
        set.add(n);
      }
    }
    const sorted = Array.from(set).sort((a, b) => a - b).slice(0, 6);
    return sorted.length >= 2 ? sorted : [25, 50, 100];
  }

  function renderPedalStepsUi() {
    if (!els.pedalStepsBlock || !els.pedalStepsChips) return;
    els.pedalStepsBlock.hidden = currentPedalMode !== "stepped_3";
    els.pedalStepsChips.replaceChildren();
    for (const step of currentPedalSteps) {
      const chip = document.createElement("span");
      chip.className = "step-chip tabular";
      chip.textContent = `%${step}`;
      if (currentPedalSteps.length > 2) {
        const rm = document.createElement("button");
        rm.type = "button";
        rm.setAttribute("aria-label", `Remove step %${step}`);
        rm.textContent = "×";
        rm.addEventListener("click", () => {
          currentPedalSteps = sanitizePedalSteps(currentPedalSteps.filter((s) => s !== step));
          renderPedalStepsUi();
          pushRaceSettings(true);
        });
        chip.appendChild(rm);
      }
      els.pedalStepsChips.appendChild(chip);
    }
  }

  function sanitizeCustomCurve(raw) {
    if (!Array.isArray(raw) || raw.length !== 4) return [...DEFAULT_CUSTOM_CURVE];
    const pts = raw.map((v) => {
      const n = Number(v);
      return Number.isFinite(n) ? Math.max(0, Math.min(1, n)) : 0;
    });
    for (let i = 1; i < 4; i++) {
      if (pts[i] < pts[i - 1]) pts[i] = pts[i - 1];
    }
    pts[3] = Math.max(0.35, Math.min(1, pts[3]));
    return pts.map((v) => Math.round(v * 10000) / 10000);
  }

  function evaluateCustomCurve(norm, curve) {
    if (!Number.isFinite(norm) || norm <= 0) return 0;
    const pts = sanitizeCustomCurve(curve);
    const ys = [0, pts[0], pts[1], pts[2], pts[3]];
    if (norm >= 1) return ys[4];
    const h = 0.25;
    const d = [0, 1, 2, 3].map((k) => (ys[k + 1] - ys[k]) / h);
    const m = [d[0], 0, 0, 0, d[3]];
    for (let k = 1; k <= 3; k++) {
      m[k] = d[k - 1] <= 0 || d[k] <= 0 ? 0 : (2 * d[k - 1] * d[k]) / (d[k - 1] + d[k]);
    }
    if (m[0] > 3 * d[0]) m[0] = 3 * d[0];
    if (m[4] > 3 * d[3]) m[4] = 3 * d[3];
    const idx = Math.min(3, Math.max(0, Math.floor(norm / h)));
    const t = (norm - idx * h) / h;
    const t2 = t * t;
    const t3 = t2 * t;
    const val = (2 * t3 - 3 * t2 + 1) * ys[idx]
      + (t3 - 2 * t2 + t) * h * m[idx]
      + (-2 * t3 + 3 * t2) * ys[idx + 1]
      + (t3 - t2) * h * m[idx + 1];
    return Math.max(0, Math.min(1, val));
  }

  function initCurveGrid() {
    if (!els.curveGrid || !els.curveGhostHandles) return;
    const ns = "http://www.w3.org/2000/svg";
    const cx = 180;
    const cy = 75;
    const halfW = 164;
    const halfH = 61;
    els.curveGrid.replaceChildren();
    for (const frac of [0.25, 0.5, 0.75, 1.0]) {
      for (const sign of [-1, 1]) {
        const vx = cx + sign * frac * halfW;
        const vl = document.createElementNS(ns, "line");
        vl.setAttribute("x1", vx.toFixed(1));
        vl.setAttribute("y1", "14");
        vl.setAttribute("x2", vx.toFixed(1));
        vl.setAttribute("y2", "136");
        vl.setAttribute("class", "curve-grid-line");
        els.curveGrid.appendChild(vl);

        const hy = cy - sign * frac * halfH;
        const hl = document.createElementNS(ns, "line");
        hl.setAttribute("x1", "16");
        hl.setAttribute("y1", hy.toFixed(1));
        hl.setAttribute("x2", "344");
        hl.setAttribute("y2", hy.toFixed(1));
        hl.setAttribute("class", "curve-grid-line");
        els.curveGrid.appendChild(hl);
      }
    }
    els.curveGhostHandles.replaceChildren();
    for (let i = 0; i < 4; i++) {
      const c = document.createElementNS(ns, "circle");
      c.setAttribute("r", "4.5");
      c.setAttribute("class", "curve-ghost-handle");
      els.curveGhostHandles.appendChild(c);
    }
  }
  initCurveGrid();

  function renderCurveEditor() {
    if (!els.curveSvg || !els.curvePath) return;
    const cx = 180;
    const cy = 75;
    const halfW = 164;
    const halfH = 61;
    const linearity = Number(els.sliderRaceLinearity ? els.sliderRaceLinearity.value : 1.35) || 1.35;
    const dz = (Number(els.sliderRaceDeadzone ? els.sliderRaceDeadzone.value : 3) || 0) / 100;
    const sens = Math.max(0.5, Number(els.sliderRaceSens ? els.sliderRaceSens.value : 1.0) || 1.0);

    for (const btn of els.curveModeBtns) {
      const isCustom = btn.dataset.curveMode === "custom";
      btn.setAttribute("aria-pressed", String(isCustom === currentCustomCurveEnabled));
    }

    if (els.curveDeadzone) {
      const dzPx = Math.min(halfW, (dz / sens) * halfW);
      els.curveDeadzone.setAttribute("x", (cx - dzPx).toFixed(1));
      els.curveDeadzone.setAttribute("width", Math.max(2, dzPx * 2).toFixed(1));
    }

    const pts = sanitizeCustomCurve(currentCustomCurve);
    const steps = 64;
    let dStr = "";
    for (let i = 0; i <= steps; i++) {
      const nx = (i / steps) * 2 - 1;
      const mag = Math.abs(nx);
      const outMag = currentCustomCurveEnabled
        ? evaluateCustomCurve(mag, pts)
        : Math.pow(mag, linearity);
      const oy = nx >= 0 ? outMag : -outMag;
      const px = cx + nx * halfW;
      const py = cy - oy * halfH;
      dStr += `${i === 0 ? "M" : "L"}${px.toFixed(1)},${py.toFixed(1)}`;
    }
    els.curvePath.setAttribute("d", dStr);

    const ghosts = els.curveGhostHandles ? Array.from(els.curveGhostHandles.children) : [];
    for (let i = 0; i < 4; i++) {
      const xFrac = (i + 1) * 0.25;
      const yFrac = currentCustomCurveEnabled ? pts[i] : Math.pow(xFrac, linearity);
      const handle = els.curveHandles[i];
      if (handle) {
        handle.setAttribute("cx", (cx + xFrac * halfW).toFixed(1));
        handle.setAttribute("cy", (cy - yFrac * halfH).toFixed(1));
        handle.setAttribute("aria-valuenow", String(Math.round(yFrac * 100)));
        handle.classList.toggle("dragging", activeDragHandle === i);
      }
      if (ghosts[i]) {
        ghosts[i].setAttribute("cx", (cx - xFrac * halfW).toFixed(1));
        ghosts[i].setAttribute("cy", (cy + yFrac * halfH).toFixed(1));
      }
    }

    if (els.curveLiveDot) {
      const clampedSteer = Math.max(-1, Math.min(1, liveSteerNormalized));
      const dotX = cx + clampedSteer * halfW;
      const dotY = cy - clampedSteer * halfH;
      els.curveLiveDot.setAttribute("cx", dotX.toFixed(1));
      els.curveLiveDot.setAttribute("cy", dotY.toFixed(1));
    }

    if (els.curveReadout) {
      if (activeDragHandle >= 0) {
        const xp = (activeDragHandle + 1) * 25;
        const yp = Math.round(pts[activeDragHandle] * 100);
        els.curveReadout.textContent = `%${xp} Input → %${yp} Output`;
      } else if (currentCustomCurveEnabled) {
        els.curveReadout.textContent = `Manual: ${pts.map((v) => `%${Math.round(v * 100)}`).join(" • ")}`;
      } else {
        els.curveReadout.textContent = `Automatic (Linearity ${linearity.toFixed(2)})`;
      }
    }

    if (els.sliderRaceLinearity) {
      els.sliderRaceLinearity.style.opacity = currentCustomCurveEnabled ? "0.55" : "1";
    }
  }

  function syncSliderUi(el, labelEl, valueText) {
    if (!el) return;
    if (labelEl) labelEl.textContent = valueText;
    el.setAttribute("aria-valuetext", valueText);
    if (!supportsAccentColor) {
      const min = Number(el.min || 0);
      const max = Number(el.max || 100);
      const pct = ((Number(el.value) - min) / (max - min)) * 100;
      el.style.setProperty("--progress", `${pct.toFixed(1)}%`);
    }
  }

  function findCustomPreset(id) {
    return customRacePresets.find((p) => p.id === id) || null;
  }

  function updateCustomPresetControls() {
    const activeCustom = findCustomPreset(currentRacePreset);
    if (els.btnPresetUpdate) els.btnPresetUpdate.hidden = !activeCustom;
    if (els.btnPresetDelete) els.btnPresetDelete.hidden = !activeCustom;
    if (activeCustom && els.inputPresetName && document.activeElement !== els.inputPresetName) {
      els.inputPresetName.value = activeCustom.name || "";
    }
  }

  function renderCustomPresets(presets) {
    const list = Array.isArray(presets) ? presets : [];
    const sig = list.map((p) => `${p.id}:${p.name}`).join("|") + "::" + currentRacePreset;
    customRacePresets = list;
    updateCustomPresetControls();
    if (sig === lastCustomPresetsSig) return;
    lastCustomPresetsSig = sig;
    if (!els.customPresetRow) return;
    els.customPresetRow.replaceChildren();
    els.customPresetRow.hidden = list.length === 0;
    for (const preset of list) {
      const btn = document.createElement("button");
      btn.type = "button";
      btn.className = "preset-btn";
      btn.dataset.customPresetId = preset.id;
      btn.setAttribute("aria-pressed", String(preset.id === currentRacePreset));
      btn.textContent = `★ ${preset.name}`;
      btn.addEventListener("click", () => {
        const merged = { ...preset, preset: preset.id };
        applyRaceSettingsToUi(merged, false);
        pushRaceSettings(true, preset.id);
      });
      els.customPresetRow.appendChild(btn);
    }
  }

  function applyRaceSettingsToUi(rs, skipActive = true) {
    if (!rs) return;
    if (typeof rs.max_angle === "number") {
      currentMaxAngle = rs.max_angle;
    }
    if (typeof rs.preset === "string") {
      currentRacePreset = rs.preset;
      const customObj = findCustomPreset(rs.preset);
      els.racePresetBadge.textContent = customObj ? customObj.name : (PRESET_LABELS[rs.preset] || rs.preset);
      els.racePresetBadge.className = rs.preset === "custom" ? "badge badge-amber" : "badge badge-ok";
      for (const btn of els.presetBtns) {
        btn.setAttribute("aria-pressed", String(btn.dataset.preset === rs.preset));
      }
      if (els.customPresetRow) {
        for (const btn of els.customPresetRow.querySelectorAll("[data-custom-preset-id]")) {
          btn.setAttribute("aria-pressed", String(btn.dataset.customPresetId === rs.preset));
        }
      }
      updateCustomPresetControls();
    }
    if (typeof rs.pedal_mode === "string") {
      currentPedalMode = rs.pedal_mode;
      for (const btn of els.pedalModeBtns) {
        btn.setAttribute("aria-pressed", String(btn.dataset.pedalMode === rs.pedal_mode));
      }
    }
    if (Array.isArray(rs.pedal_steps)) {
      currentPedalSteps = sanitizePedalSteps(rs.pedal_steps);
    }
    renderPedalStepsUi();
    if (typeof rs.layout === "string") {
      currentRaceLayout = rs.layout;
      for (const btn of els.raceLayoutBtns) {
        btn.setAttribute("aria-pressed", String(btn.dataset.raceLayout === rs.layout));
      }
    }
    if (typeof rs.custom_curve_enabled === "boolean") {
      currentCustomCurveEnabled = rs.custom_curve_enabled;
    }
    if (Array.isArray(rs.custom_curve) && activeDragHandle < 0) {
      currentCustomCurve = sanitizeCustomCurve(rs.custom_curve);
    }
    if (typeof rs.invert === "boolean" && (!skipActive || document.activeElement !== els.toggleRaceInvert)) {
      els.toggleRaceInvert.checked = rs.invert;
    }
    if (typeof rs.sensitivity === "number" && (!skipActive || document.activeElement !== els.sliderRaceSens)) {
      els.sliderRaceSens.value = rs.sensitivity.toFixed(2);
      syncSliderUi(els.sliderRaceSens, els.labelRaceSens, `${rs.sensitivity.toFixed(2)}x`);
    }
    if (typeof rs.max_angle === "number" && (!skipActive || document.activeElement !== els.sliderRaceAngle)) {
      els.sliderRaceAngle.value = String(Math.round(rs.max_angle));
      syncSliderUi(els.sliderRaceAngle, els.labelRaceAngle, `${Math.round(rs.max_angle)}°`);
    }
    if (typeof rs.deadzone === "number" && (!skipActive || document.activeElement !== els.sliderRaceDeadzone)) {
      const dzPct = Math.round(rs.deadzone * 100);
      els.sliderRaceDeadzone.value = String(dzPct);
      syncSliderUi(els.sliderRaceDeadzone, els.labelRaceDeadzone, `%${dzPct}`);
    }
    if (typeof rs.linearity === "number" && (!skipActive || document.activeElement !== els.sliderRaceLinearity)) {
      els.sliderRaceLinearity.value = rs.linearity.toFixed(2);
      syncSliderUi(els.sliderRaceLinearity, els.labelRaceLinearity, rs.linearity.toFixed(2));
    }
    if (typeof rs.smoothing === "number" && (!skipActive || document.activeElement !== els.sliderRaceSmoothing)) {
      const smPct = Math.round(rs.smoothing * 100);
      els.sliderRaceSmoothing.value = String(smPct);
      syncSliderUi(els.sliderRaceSmoothing, els.labelRaceSmoothing, `%${smPct}`);
    }
    renderCurveEditor();
  }

  function renderPairedDevices(devices) {
    const list = Array.isArray(devices) ? devices : [];
    const sig = list.map((d) => `${d.id}:${d.name}:${d.last_seen}`).join("|");
    if (sig === lastPairedSignature) return;
    lastPairedSignature = sig;

    els.pairedDeviceList.replaceChildren();
    els.btnRevokeAll.hidden = list.length === 0;
    if (list.length === 0) {
      const empty = document.createElement("span");
      empty.className = "muted";
      empty.textContent = "No trusted devices saved yet.";
      els.pairedDeviceList.appendChild(empty);
      return;
    }

    for (const dev of list) {
      const row = document.createElement("div");
      row.className = "device-item";

      const info = document.createElement("span");
      info.textContent = dev.name || dev.id;

      const btn = document.createElement("button");
      btn.type = "button";
      btn.className = "btn btn-secondary btn-sm";
      btn.textContent = "Remove";
      btn.addEventListener("click", async () => {
        const res = await postJson(`/api/devices/${encodeURIComponent(dev.id)}/revoke`);
        if (res && Array.isArray(res.devices)) {
          lastPairedSignature = "";
          renderPairedDevices(res.devices);
        }
      });

      row.append(info, btn);
      els.pairedDeviceList.appendChild(row);
    }
  }

  function applyStatus(data) {
    els.pcHostLabel.textContent = `${data.pc_name} • Local Control Center`;
    if (els.appVersionPill && data.version) {
      els.appVersionPill.textContent = `v${data.version}`;
    }
    els.lanAddr.textContent = `${data.lan_ip}:${data.port}`;
    els.pinValue.textContent = data.pin;
    if (lastPin && lastPin !== data.pin) {
      els.qrImg.src = `/api/qr.png?t=${Date.now()}`;
    }
    lastPin = data.pin;
    els.btnAdbApk.hidden = !data.apk_ready;
    renderPairedDevices(data.paired_devices);

    const autoStart = data.autostart || {};
    if (els.toggleAutostart) {
      els.toggleAutostart.disabled = autoStart.supported === false;
      if (document.activeElement !== els.toggleAutostart && typeof autoStart.enabled === "boolean") {
        els.toggleAutostart.checked = autoStart.enabled;
      }
    }
    if (els.toggleAutostartAdmin) {
      els.toggleAutostartAdmin.disabled = autoStart.supported === false;
      if (document.activeElement !== els.toggleAutostartAdmin) {
        els.toggleAutostartAdmin.checked = Boolean(autoStart.run_as_admin) || (!autoStart.enabled && Boolean(autoStart.runas_compat));
      }
    }
    if (els.autostartFeedback && autoStart.warning && !els.autostartFeedback.dataset.userMsg) {
      els.autostartFeedback.textContent = autoStart.warning;
      els.autostartFeedback.classList.add("err");
    }

    const uac = data.uac_helper || {};
    if (els.uacHelperBadge) {
      if (uac.ready) {
        els.uacHelperBadge.textContent = "Ready";
        els.uacHelperBadge.className = "badge badge-ok";
      } else if (uac.installed && uac.running) {
        els.uacHelperBadge.textContent = "Needs Admin Relaunch";
        els.uacHelperBadge.className = "badge badge-amber";
      } else if (uac.installed) {
        els.uacHelperBadge.textContent = "Stopped";
        els.uacHelperBadge.className = "badge badge-amber";
      } else if (uac.supported === false) {
        els.uacHelperBadge.textContent = "Windows Only";
        els.uacHelperBadge.className = "badge";
      } else {
        els.uacHelperBadge.textContent = "Not Installed";
        els.uacHelperBadge.className = "badge";
      }
    }
    if (els.btnUacInstall) {
      els.btnUacInstall.hidden = uac.supported === false || Boolean(uac.ready);
      els.btnUacInstall.textContent = uac.installed ? "Repair / Start Helper" : "Enable UAC Helper";
    }
    if (els.btnUacUninstall) {
      els.btnUacUninstall.hidden = !Boolean(uac.installed);
    }

    const wasPhoneConnected = phoneConnected;
    phoneConnected = Boolean(data.connected);
    if (phoneConnected !== wasPhoneConnected) {
      els.connectionGrid.dataset.state = phoneConnected ? "connected" : "idle";
      if (!phoneConnected || !els.pairingOptions.contains(document.activeElement)) {
        els.pairingOptions.open = !phoneConnected;
      }
      if (!phoneConnected || !els.adbOptions.contains(document.activeElement)) {
        els.adbOptions.open = !phoneConnected;
      }
      els.pairingTitle.textContent = phoneConnected ? "Pair another device" : "Pair over Wi-Fi";
    }
    if (!phoneConnected) {
      phoneFsLoadedForConn = false;
      els.phoneFsBadge.textContent = "No Connection";
      els.phoneFsBadge.className = "badge";
      if (els.musicPhoneBadge) {
        els.musicPhoneBadge.textContent = "No Connection";
        els.musicPhoneBadge.className = "badge";
      }
    } else if (!wasPhoneConnected) {
      els.phoneFsBadge.textContent = data.device_name || "Connected";
      els.phoneFsBadge.className = "badge badge-ok";
      if (els.musicPhoneBadge) {
        els.musicPhoneBadge.textContent = data.device_name || "Connected";
        els.musicPhoneBadge.className = "badge badge-ok";
      }
      if (els.tabPhoneFiles && els.tabPhoneFiles.getAttribute("aria-selected") === "true") {
        loadPhoneFiles(phoneFsPath || "");
      }
    }

    const pt = data.phone_transfer || {};
    if (pt.active) {
      els.phoneTransferBox.hidden = false;
      const verb = pt.direction === "push" ? "Sending to phone" : "Downloading to PC";
      els.phoneTransferLabel.textContent = `${verb}: ${pt.name || ""}`;
      const done = Number(pt.bytes_done || 0);
      const total = Number(pt.total_bytes || 0);
      if (total > 0) {
        const pct = Math.min(100, Math.round((done / total) * 100));
        els.phoneTransferProgress.value = pct;
        els.phoneTransferPct.textContent = `${pct}%`;
      } else {
        els.phoneTransferProgress.removeAttribute("value");
        els.phoneTransferPct.textContent = formatBytes(done);
      }
    } else if (!els.phoneTransferBox.dataset.clientBusy) {
      els.phoneTransferBox.hidden = true;
    }

    if (data.connected) {
      els.connPill.dataset.state = "connected";
      els.connText.textContent = data.device_name || "Connected";
      els.pingPill.hidden = false;
      els.pingText.textContent = `${data.ping_ms} ms`;
      els.modeBadge.textContent = MODE_LABELS[data.active_mode] || data.active_mode;
      els.modeBadge.className = "badge badge-ok";
      els.sessDevice.textContent = data.device_name || "Android";
      els.sessTransport.textContent = (data.transport || "wifi").toUpperCase();
      els.sessMode.textContent = MODE_LABELS[data.active_mode] || data.active_mode;
      els.sessPing.textContent = `${data.ping_ms} ms`;
    } else {
      els.connPill.dataset.state = "idle";
      els.connText.textContent = "Waiting for connection";
      els.pingPill.hidden = true;
      els.modeBadge.textContent = "Idle";
      els.modeBadge.className = "badge";
      els.sessDevice.textContent = "—";
      els.sessTransport.textContent = "—";
      els.sessMode.textContent = "—";
      els.sessPing.textContent = "—";
    }

    const gp = data.gamepad || {};
    const raceDriver = gp.race_driver || "xinput";
    const vjoy = gp.vjoy || {};
    const bindHelper = gp.bind_helper || {};
    const padSuspended = Boolean(gp.suspended);

    if (els.btnPadConnect && els.btnPadDisconnect) {
      els.btnPadConnect.setAttribute("aria-pressed", padSuspended ? "false" : "true");
      els.btnPadDisconnect.setAttribute("aria-pressed", padSuspended ? "true" : "false");
    }
    if (els.padLinkNote) {
      els.padLinkNote.textContent = padSuspended
        ? "Virtual controller disconnected: games no longer see the device and input is ignored."
        : "Virtual controller connected: phone input reaches the game.";
    }

    for (const btn of els.raceDriverBtns) {
      btn.setAttribute("aria-pressed", String(btn.dataset.raceDriver === raceDriver));
    }

    if (els.labelPedalBrake && els.labelPedalThrottle) {
      if (raceDriver === "vjoy") {
        els.labelPedalBrake.textContent = `Brake (${vjoy.brake_axis || "Z"})`;
        els.labelPedalThrottle.textContent = `Throttle (${vjoy.throttle_axis || "Y"})`;
      } else {
        els.labelPedalBrake.textContent = "Brake (LT)";
        els.labelPedalThrottle.textContent = "Throttle (RT)";
      }
    }

    if (raceDriver === "vjoy") {
      if (padSuspended) {
        els.vigemBadge.textContent = "Disconnected";
        els.vigemBadge.className = "badge badge-amber";
        els.vigemNote.textContent = "The vJoy wheel was disconnected; press Connected to reattach it.";
      } else if (!vjoy.dll_found) {
        els.vigemBadge.textContent = "vJoy Missing";
        els.vigemBadge.className = "badge badge-err";
        els.vigemNote.textContent = vjoy.error || "The vJoy driver is not installed.";
      } else if (!vjoy.driver_enabled) {
        els.vigemBadge.textContent = "vJoy Off";
        els.vigemBadge.className = "badge badge-amber";
        els.vigemNote.textContent = "The vJoy driver is off. Enable and configure it in one tap with the button below.";
      } else if (vjoy.error) {
        els.vigemBadge.textContent = "vJoy Warning";
        els.vigemBadge.className = "badge badge-amber";
        els.vigemNote.textContent = vjoy.error;
      } else if (gp.initialized || vjoy.acquired) {
        els.vigemBadge.textContent = "vJoy Wheel Active";
        els.vigemBadge.className = "badge badge-ok";
        els.vigemNote.textContent = "vJoy DirectInput wheel active (Xbox 360 pad hidden).";
      } else {
        els.vigemBadge.textContent = "vJoy Ready";
        els.vigemBadge.className = "badge badge-ok";
        els.vigemNote.textContent = "DirectInput Wheel mode selected; it activates when the phone enters Wheel mode.";
      }

      const needsVjoyConfig = !vjoy.driver_enabled || Boolean(vjoy.error);
      if (els.vjoyActionBox) {
        els.vjoyActionBox.hidden = !needsVjoyConfig && !vjoyConfigureBusy;
      }
      if (els.btnVjoyConfigure) {
        els.btnVjoyConfigure.disabled = vjoyConfigureBusy || !vjoy.can_configure;
      }
      if (els.forzaBindHelper) {
        els.forzaBindHelper.hidden = !Boolean(vjoy.driver_enabled) || Boolean(vjoy.error);
      }
    } else {
      if (els.vjoyActionBox) els.vjoyActionBox.hidden = true;
      if (els.forzaBindHelper) els.forzaBindHelper.hidden = true;

      if (padSuspended) {
        els.vigemBadge.textContent = "Disconnected";
        els.vigemBadge.className = "badge badge-amber";
        els.vigemNote.textContent = "The virtual Xbox 360 pad was disconnected manually; games no longer see it.";
      } else if (gp.error) {
        els.vigemBadge.textContent = "Error";
        els.vigemBadge.className = "badge badge-err";
        els.vigemNote.textContent = gp.error;
      } else if (gp.initialized) {
        els.vigemBadge.textContent = "Xbox 360 Active";
        els.vigemBadge.className = "badge badge-ok";
        els.vigemNote.textContent = "The ViGEmBus virtual Xbox 360 controller is active.";
      } else {
        els.vigemBadge.textContent = gp.available ? "Ready" : "Missing";
        els.vigemBadge.className = gp.available ? "badge" : "badge badge-err";
        els.vigemNote.textContent = "The virtual Xbox 360 pad activates automatically when the phone enters Wheel or Gamepad mode.";
      }
    }

    const helperBusy = bindHelper.phase && bindHelper.phase !== "idle";
    for (const btn of els.testAxisBtns) {
      btn.setAttribute("aria-pressed", String(Boolean(helperBusy && btn.dataset.testAxis === bindHelper.axis)));
    }
    if (els.bindHelperStatus) {
      if (helperBusy) {
        bindHelperErrorText = "";
        els.bindHelperStatus.textContent = bindHelper.message || "";
        els.bindHelperStatus.classList.remove("err");
      } else if (!bindHelperErrorText) {
        els.bindHelperStatus.textContent = "";
        els.bindHelperStatus.classList.remove("err");
      }
    }

    const steer = Number(gp.steer || 0);
    liveSteerNormalized = steer;
    const rotorDeg = Math.round(steer * 90);
    const wheelDeg = Math.round(steer * currentMaxAngle);
    els.wheelRotor.style.transform = `rotate(${rotorDeg}deg)`;
    els.steerDeg.textContent = `${wheelDeg > 0 ? "+" : ""}${wheelDeg}°`;

    const throttle = Math.max(0, Math.min(1, Number(gp.throttle || 0)));
    const brake = Math.max(0, Math.min(1, Number(gp.brake || 0)));
    els.barThrottle.style.transform = `scaleX(${throttle})`;
    els.valThrottle.textContent = `${Math.round(throttle * 100)}%`;
    els.barBrake.style.transform = `scaleX(${brake})`;
    els.valBrake.textContent = `${Math.round(brake * 100)}%`;

    els.stickLeft.textContent = `${Number(gp.lx || 0).toFixed(2)}, ${Number(gp.ly || 0).toFixed(2)}`;
    els.stickRight.textContent = `${Number(gp.rx || 0).toFixed(2)}, ${Number(gp.ry || 0).toFixed(2)}`;

    const mask = Number(gp.buttons || 0);
    for (const node of els.btnMatrixItems) {
      const bit = Number(node.dataset.bit || 0);
      node.classList.toggle("active", Boolean(mask & bit));
    }

    const tel = data.telemetry || {};
    if (els.toggleTelemetry && document.activeElement !== els.toggleTelemetry) {
      els.toggleTelemetry.checked = Boolean(tel.enabled);
    }
    if (els.telemetryStatusText) {
      if (tel.error) {
        els.telemetryStatusText.textContent = tel.error;
        els.telemetryStatusText.className = "badge badge-err tabular";
      } else if (tel.active && tel.latest) {
        const l = tel.latest;
        els.telemetryStatusText.textContent = `${Math.round(l.speed_kmh || 0)} km/s • Gear ${l.gear || "N"}`;
        els.telemetryStatusText.className = "badge badge-ok tabular";
      } else if (tel.enabled) {
        els.telemetryStatusText.textContent = `Dinleniyor (UDP ${tel.port || 5300})`;
        els.telemetryStatusText.className = "badge badge-amber tabular";
      } else {
        els.telemetryStatusText.textContent = "Off (Optional)";
        els.telemetryStatusText.className = "badge tabular";
      }
    }

    if (typeof data.mouse_sensitivity === "number" && document.activeElement !== els.sliderMouse) {
      els.sliderMouse.value = String(data.mouse_sensitivity);
      syncSliderUi(els.sliderMouse, els.labelMouse, `${data.mouse_sensitivity.toFixed(1)}x`);
    }
    if (typeof data.scroll_sensitivity === "number" && document.activeElement !== els.sliderScroll) {
      els.sliderScroll.value = String(data.scroll_sensitivity);
      syncSliderUi(els.sliderScroll, els.labelScroll, `${data.scroll_sensitivity.toFixed(1)}x`);
    }
    if (Array.isArray(data.custom_race_presets)) {
      renderCustomPresets(data.custom_race_presets);
    }
    if (data.race_settings && Date.now() > raceSyncLockUntil) {
      applyRaceSettingsToUi(data.race_settings, true);
    } else {
      renderCurveEditor();
    }

    const inp = data.input || {};
    const sentCount = Number(inp.events_sent || 0);
    els.inputBadge.textContent = inp.last_action
      ? `${inp.last_action} • ${sentCount}`
      : `SendInput • ${sentCount}`;
    const uipiBlocked = Boolean(inp.uipi_blocked) || Number(inp.last_error || 0) === 5;
    if (els.adminRelaunchRow) {
      els.adminRelaunchRow.hidden = Boolean(inp.elevated);
    }
    if (uipiBlocked) {
      els.inputError.textContent = "The foreground window runs as Administrator, so Windows blocked mouse input. Click 'Run as Administrator' below to control elevated apps.";
      els.inputError.classList.add("err");
    } else {
      els.inputError.textContent = "";
      els.inputError.classList.remove("err");
    }

    const cam = data.camera || {};
    els.camRes.textContent = `${cam.width || 1280} × ${cam.height || 720}`;
    els.camFps.textContent = `${cam.fps || 0} FPS`;
    els.camKbps.textContent = `${Math.round(cam.kbps || 0)} kbps`;
    els.camFrames.textContent = String(cam.frames_pushed || 0);
    els.camError.textContent = cam.error || "";
    els.camError.classList.toggle("err", Boolean(cam.error));
    els.camBadge.textContent = cam.active ? "Live" : "Idle";
    els.camBadge.className = cam.active ? "badge badge-ok" : "badge";

    if (cam.active && els.toggleCamPreview.checked && !previewTimer) {
      startCamPreview();
    } else if ((!cam.active || !els.toggleCamPreview.checked) && previewTimer) {
      stopCamPreview();
    }

    if (!cam.active && !els.camPreviewImg.hidden) {
      els.camPreviewImg.hidden = true;
      els.camPreviewEmpty.hidden = false;
    }

    const pm = data.pc_media || {};
    const pmAllowed = Boolean(pm.allow_remote_media);
    const pmCamActive = Boolean(pm.camera_active);
    const pmMicActive = Boolean(pm.mic_active);
    const pmPhoneMicActive = Boolean(pm.phone_mic_active);
    const pmAnyActive = pmCamActive || pmMicActive || pmPhoneMicActive;

    if (els.mediaLiveBanner) {
      els.mediaLiveBanner.hidden = !pmAnyActive;
      if (pmAnyActive && els.mediaLiveText) {
        const activeParts = [];
        if (pmCamActive) activeParts.push("PC Camera");
        if (pmMicActive) activeParts.push("PC Mic");
        if (pmPhoneMicActive) activeParts.push("Phone Mic -> PC");
        els.mediaLiveText.textContent = `Live remote media active: ${activeParts.join(" · ")}`;
      }
    }
    if (els.pcMediaBadge) {
      els.pcMediaBadge.textContent = pmAnyActive ? "Live" : (pmAllowed ? "Allowed" : "Disabled");
      els.pcMediaBadge.className = pmAnyActive ? "badge badge-amber" : (pmAllowed ? "badge badge-ok" : "badge");
    }
    if (els.togglePcMediaAllow && document.activeElement !== els.togglePcMediaAllow) {
      els.togglePcMediaAllow.checked = pmAllowed;
    }
    if (els.pcMediaCamStatus) {
      els.pcMediaCamStatus.textContent = pm.camera_error
        ? `Error: ${pm.camera_error}`
        : pmCamActive
          ? `Live (${Number(pm.camera_fps || 0).toFixed(0)} fps)`
          : (pm.cv2_available === false ? "OpenCV unavailable" : "Idle");
      els.pcMediaCamStatus.classList.toggle("err", Boolean(pm.camera_error));
    }
    if (els.pcMediaMicStatus) {
      els.pcMediaMicStatus.textContent = pm.mic_error
        ? `Error: ${pm.mic_error}`
        : pmMicActive
          ? `Live (level ${Math.round((pm.mic_level || 0) * 100)}%)`
          : "Idle";
      els.pcMediaMicStatus.classList.toggle("err", Boolean(pm.mic_error));
    }
    if (els.pcMediaPhoneMicStatus) {
      els.pcMediaPhoneMicStatus.textContent = pm.phone_mic_error
        ? `Error: ${pm.phone_mic_error}`
        : pmPhoneMicActive
          ? `Receiving -> ${pm.phone_mic_output_name || "Default"}`
          : "Idle";
      els.pcMediaPhoneMicStatus.classList.toggle("err", Boolean(pm.phone_mic_error));
    }
    if (els.btnPcMediaStop) {
      els.btnPcMediaStop.disabled = !pmAnyActive;
    }
    if (els.selectPhoneMicOutput && document.activeElement !== els.selectPhoneMicOutput && pm.phone_mic_output_index !== undefined) {
      const targetVal = String(pm.phone_mic_output_index);
      if (Array.from(els.selectPhoneMicOutput.options).some((opt) => opt.value === targetVal)) {
        els.selectPhoneMicOutput.value = targetVal;
      }
    }
  }

  async function refreshAdbDevices() {
    try {
      const res = await fetch("/api/adb/devices");
      const data = await res.json();
      els.btnAdbApk.hidden = !data.apk_ready;
      els.btnAdbTools.hidden = Boolean(data.adb_available);
      if (!data.adb_available) {
        const msg = document.createElement("span");
        msg.className = "muted";
        msg.textContent = "ADB not found. Click Install ADB.";
        els.adbDeviceList.replaceChildren(msg);
        return;
      }
      if (!data.devices || data.devices.length === 0) {
        const msg = document.createElement("span");
        msg.className = "muted";
        msg.textContent = "No USB-connected Android device found.";
        els.adbDeviceList.replaceChildren(msg);
        return;
      }
      const nodes = data.devices.map((d) => {
        const row = document.createElement("div");
        row.className = "device-item";
        const nameSpan = document.createElement("span");
        nameSpan.textContent = d.model ? `${d.model} (${d.serial})` : d.serial;
        const badge = document.createElement("span");
        badge.className = d.state === "device" ? "badge badge-ok" : "badge badge-amber";
        badge.textContent = d.state;
        row.append(nameSpan, badge);
        return row;
      });
      els.adbDeviceList.replaceChildren(...nodes);
    } catch {
      const msg = document.createElement("span");
      msg.className = "muted";
      msg.textContent = "Could not read USB devices.";
      els.adbDeviceList.replaceChildren(msg);
    }
  }

  async function postJson(url, body = {}) {
    const res = await fetch(url, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify(body),
    });
    return res.json();
  }

  document.getElementById("btn-regen-pin").addEventListener("click", async () => {
    const data = await postJson("/api/pin/regenerate");
    els.pinValue.textContent = data.pin;
    els.qrImg.src = `/api/qr.png?t=${Date.now()}`;
  });

  if (els.btnRevokeAll) {
    els.btnRevokeAll.addEventListener("click", async () => {
      const res = await postJson("/api/devices/revoke-all");
      if (res && Array.isArray(res.devices)) {
        lastPairedSignature = "";
        renderPairedDevices(res.devices);
      }
    });
  }

  async function submitAutostart(desiredEnabled, desiredAdmin) {
    if (!els.toggleAutostart) return;
    els.toggleAutostart.disabled = true;
    if (els.toggleAutostartAdmin) els.toggleAutostartAdmin.disabled = true;
    try {
      const res = await postJson("/api/autostart", {
        enabled: desiredEnabled,
        run_as_admin: desiredAdmin,
      });
      if (typeof res.enabled === "boolean") {
        els.toggleAutostart.checked = res.enabled;
      }
      if (els.toggleAutostartAdmin && typeof res.run_as_admin === "boolean") {
        els.toggleAutostartAdmin.checked = res.run_as_admin;
      }
      if (els.autostartFeedback) {
        els.autostartFeedback.dataset.userMsg = "1";
        els.autostartFeedback.textContent = res.message || "";
        els.autostartFeedback.classList.toggle("err", !res.ok || Boolean(res.warning));
      }
    } catch {
      els.toggleAutostart.checked = !desiredEnabled;
      if (els.autostartFeedback) {
        els.autostartFeedback.dataset.userMsg = "1";
        els.autostartFeedback.textContent = "Could not update the startup setting.";
        els.autostartFeedback.classList.add("err");
      }
    } finally {
      els.toggleAutostart.disabled = false;
      if (els.toggleAutostartAdmin) els.toggleAutostartAdmin.disabled = false;
    }
  }

  if (els.toggleAutostart) {
    els.toggleAutostart.addEventListener("change", () => {
      const desired = Boolean(els.toggleAutostart.checked);
      const wantAdmin = els.toggleAutostartAdmin ? Boolean(els.toggleAutostartAdmin.checked) : null;
      submitAutostart(desired, wantAdmin);
    });
  }

  if (els.toggleAutostartAdmin) {
    els.toggleAutostartAdmin.addEventListener("change", () => {
      if (els.toggleAutostart && els.toggleAutostart.checked) {
        submitAutostart(true, Boolean(els.toggleAutostartAdmin.checked));
      }
    });
  }

  if (els.btnUacInstall) {
    els.btnUacInstall.addEventListener("click", async () => {
      els.btnUacInstall.disabled = true;
      if (els.uacHelperFeedback) {
        els.uacHelperFeedback.textContent = "Waiting for admin approval to install UAC Helper...";
        els.uacHelperFeedback.classList.remove("err");
      }
      try {
        const res = await postJson("/api/uac-helper/install", {});
        if (els.uacHelperFeedback) {
          els.uacHelperFeedback.textContent = res.message || "";
          els.uacHelperFeedback.classList.toggle("err", !res.ok);
        }
        fetch("/api/status").then((r) => r.json()).then(applyStatus).catch(() => {});
      } catch {
        if (els.uacHelperFeedback) {
          els.uacHelperFeedback.textContent = "Could not install UAC Helper service.";
          els.uacHelperFeedback.classList.add("err");
        }
      } finally {
        els.btnUacInstall.disabled = false;
      }
    });
  }

  if (els.btnUacUninstall) {
    els.btnUacUninstall.addEventListener("click", async () => {
      els.btnUacUninstall.disabled = true;
      if (els.uacHelperFeedback) {
        els.uacHelperFeedback.textContent = "Removing UAC Helper service...";
        els.uacHelperFeedback.classList.remove("err");
      }
      try {
        const res = await postJson("/api/uac-helper/uninstall", {});
        if (els.uacHelperFeedback) {
          els.uacHelperFeedback.textContent = res.message || "";
          els.uacHelperFeedback.classList.toggle("err", !res.ok);
        }
        fetch("/api/status").then((r) => r.json()).then(applyStatus).catch(() => {});
      } catch {
        if (els.uacHelperFeedback) {
          els.uacHelperFeedback.textContent = "Could not remove UAC Helper service.";
          els.uacHelperFeedback.classList.add("err");
        }
      } finally {
        els.btnUacUninstall.disabled = false;
      }
    });
  }

  const btnCopyPin = document.getElementById("btn-copy-pin");
  if (btnCopyPin) {
    btnCopyPin.addEventListener("click", async () => {
      const pin = (els.pinValue.textContent || "").trim();
      if (!pin || pin === "------") return;
      try {
        if (navigator.clipboard && navigator.clipboard.writeText) {
          await navigator.clipboard.writeText(pin);
        } else {
          const tmp = document.createElement("textarea");
          tmp.value = pin;
          document.body.appendChild(tmp);
          tmp.select();
          document.execCommand("copy");
          tmp.remove();
        }
        btnCopyPin.textContent = "Copied ✓";
        setTimeout(() => {
          btnCopyPin.textContent = "Copy";
        }, 1500);
      } catch {
        // ignore clipboard denial
      }
    });
  }

  document.getElementById("btn-adb-refresh").addEventListener("click", refreshAdbDevices);

  document.getElementById("btn-adb-connect").addEventListener("click", async () => {
    els.adbFeedback.textContent = "Setting up USB bridge...";
    els.adbFeedback.classList.remove("err");
    const res = await postJson("/api/adb/connect");
    els.adbFeedback.textContent = res.message || "";
    els.adbFeedback.classList.toggle("err", !res.ok);
    refreshAdbDevices();
  });

  els.btnAdbTools.addEventListener("click", async () => {
    els.btnAdbTools.disabled = true;
    els.adbFeedback.textContent = "Downloading Google platform-tools...";
    els.adbFeedback.classList.remove("err");
    const res = await postJson("/api/adb/install-tools");
    els.adbFeedback.textContent = res.message || "";
    els.adbFeedback.classList.toggle("err", !res.ok);
    els.btnAdbTools.disabled = false;
    refreshAdbDevices();
  });

  document.getElementById("btn-adb-apk").addEventListener("click", async () => {
    els.adbFeedback.textContent = "Installing APK on phone...";
    els.adbFeedback.classList.remove("err");
    const res = await postJson("/api/adb/install-apk");
    els.adbFeedback.textContent = res.message || "";
    els.adbFeedback.classList.toggle("err", !res.ok);
  });

  document.getElementById("btn-reset-pad").addEventListener("click", () => postJson("/api/gamepad/reset"));

  if (els.btnPadDisconnect) {
    els.btnPadDisconnect.addEventListener("click", async () => {
      await postJson("/api/gamepad/disconnect");
      fetch("/api/status").then((r) => r.json()).then(applyStatus).catch(() => {});
    });
  }
  if (els.btnPadConnect) {
    els.btnPadConnect.addEventListener("click", async () => {
      await postJson("/api/gamepad/connect");
      fetch("/api/status").then((r) => r.json()).then(applyStatus).catch(() => {});
    });
  }

  for (const btn of els.raceDriverBtns) {
    btn.addEventListener("click", async () => {
      const driver = btn.dataset.raceDriver;
      if (!driver) return;
      bindHelperErrorText = "";
      const res = await postJson("/api/gamepad/driver", { driver });
      if (res && res.ok) {
        fetch("/api/status").then((r) => r.json()).then(applyStatus).catch(() => {});
      }
    });
  }

  if (els.btnVjoyConfigure) {
    els.btnVjoyConfigure.addEventListener("click", async () => {
      vjoyConfigureBusy = true;
      els.btnVjoyConfigure.disabled = true;
      els.vjoyFeedback.textContent = "Waiting for admin approval and configuring vJoy...";
      els.vjoyFeedback.classList.remove("err");
      try {
        const res = await postJson("/api/gamepad/vjoy/configure");
        els.vjoyFeedback.textContent = res.message || "";
        els.vjoyFeedback.classList.toggle("err", !res.ok);
        if (res.ok && els.bindHelperStatus) {
          bindHelperErrorText = res.message || "";
          els.bindHelperStatus.textContent = bindHelperErrorText;
          els.bindHelperStatus.classList.remove("err");
        }
        fetch("/api/status").then((r) => r.json()).then(applyStatus).catch(() => {});
      } catch {
        els.vjoyFeedback.textContent = "vJoy configuration request failed.";
        els.vjoyFeedback.classList.add("err");
      } finally {
        vjoyConfigureBusy = false;
        els.btnVjoyConfigure.disabled = false;
      }
    });
  }

  for (const btn of els.testAxisBtns) {
    btn.addEventListener("click", async () => {
      const axis = btn.dataset.testAxis;
      if (!axis) return;
      bindHelperErrorText = "";
      const res = await postJson("/api/gamepad/test-axis", { axis, delay_sec: 3.0 });
      if (!res.ok && els.bindHelperStatus) {
        bindHelperErrorText = res.message || "Could not start the test.";
        els.bindHelperStatus.textContent = bindHelperErrorText;
        els.bindHelperStatus.classList.add("err");
      } else {
        fetch("/api/status").then((r) => r.json()).then(applyStatus).catch(() => {});
      }
    });
  }

  let settingsDebounce = null;
  function pushSettings() {
    clearTimeout(settingsDebounce);
    settingsDebounce = setTimeout(() => {
      postJson("/api/settings", {
        mouse_sensitivity: Number(els.sliderMouse.value),
        scroll_sensitivity: Number(els.sliderScroll.value),
      });
    }, 120);
  }

  els.sliderMouse.addEventListener("input", () => {
    syncSliderUi(els.sliderMouse, els.labelMouse, `${Number(els.sliderMouse.value).toFixed(1)}x`);
    pushSettings();
  });

  els.sliderScroll.addEventListener("input", () => {
    syncSliderUi(els.sliderScroll, els.labelScroll, `${Number(els.sliderScroll.value).toFixed(1)}x`);
    pushSettings();
  });

  let raceSettingsDebounce = null;
  function collectRacePayload(presetOverride = null) {
    return {
      preset: presetOverride || currentRacePreset,
      sensitivity: Number(els.sliderRaceSens.value),
      max_angle: Number(els.sliderRaceAngle.value),
      deadzone: Number(els.sliderRaceDeadzone.value) / 100,
      linearity: Number(els.sliderRaceLinearity.value),
      smoothing: Number(els.sliderRaceSmoothing.value) / 100,
      invert: Boolean(els.toggleRaceInvert.checked),
      pedal_mode: currentPedalMode,
      pedal_steps: sanitizePedalSteps(currentPedalSteps),
      layout: currentRaceLayout,
      custom_curve_enabled: Boolean(currentCustomCurveEnabled),
      custom_curve: sanitizeCustomCurve(currentCustomCurve),
    };
  }

  function setPresetFeedback(msg, isErr = false) {
    if (!els.presetFeedback) return;
    els.presetFeedback.textContent = msg || "";
    els.presetFeedback.classList.toggle("err", Boolean(isErr));
  }

  function applyCurvePointChange(idx, nextY, immediateSync = false) {
    const pts = [...currentCustomCurve];
    const minAllowed = idx === 3 ? Math.max(0.35, pts[2]) : (idx === 0 ? 0 : pts[idx - 1]);
    const maxAllowed = idx === 3 ? 1.0 : pts[idx + 1];
    pts[idx] = Math.round(Math.max(minAllowed, Math.min(maxAllowed, nextY)) * 100) / 100;
    currentCustomCurve = sanitizeCustomCurve(pts);
    currentCustomCurveEnabled = true;
    currentRacePreset = "custom";
    applyRaceSettingsToUi({ preset: "custom" }, false);
    pushRaceSettings(immediateSync, "custom");
  }

  for (let i = 0; i < 4; i++) {
    const handle = els.curveHandles[i];
    if (!handle || !els.curveSvg) continue;

    handle.addEventListener("pointerdown", (e) => {
      e.preventDefault();
      activeDragHandle = i;
      handle.setPointerCapture(e.pointerId);
      renderCurveEditor();
    });

    handle.addEventListener("pointermove", (e) => {
      if (activeDragHandle !== i) return;
      const rect = els.curveSvg.getBoundingClientRect();
      if (rect.height <= 0) return;
      const svgY = ((e.clientY - rect.top) / rect.height) * 150;
      const outY = (75 - svgY) / 61;
      applyCurvePointChange(i, outY, false);
    });

    const finishDrag = () => {
      if (activeDragHandle === i) {
        activeDragHandle = -1;
        renderCurveEditor();
        pushRaceSettings(true, "custom");
      }
    };
    handle.addEventListener("pointerup", finishDrag);
    handle.addEventListener("pointercancel", finishDrag);

    handle.addEventListener("keydown", (e) => {
      const step = e.shiftKey ? 0.1 : 0.02;
      if (e.key === "ArrowUp" || e.key === "ArrowRight") {
        e.preventDefault();
        applyCurvePointChange(i, currentCustomCurve[i] + step, true);
      } else if (e.key === "ArrowDown" || e.key === "ArrowLeft") {
        e.preventDefault();
        applyCurvePointChange(i, currentCustomCurve[i] - step, true);
      } else if (e.key === "Home") {
        e.preventDefault();
        applyCurvePointChange(i, 0, true);
      } else if (e.key === "End") {
        e.preventDefault();
        applyCurvePointChange(i, 1, true);
      }
    });
  }

  for (const btn of els.curveModeBtns) {
    btn.addEventListener("click", () => {
      currentCustomCurveEnabled = btn.dataset.curveMode === "custom";
      currentRacePreset = "custom";
      applyRaceSettingsToUi({ preset: "custom", custom_curve_enabled: currentCustomCurveEnabled }, false);
      pushRaceSettings(true, "custom");
    });
  }

  for (const btn of els.curveTemplateBtns) {
    btn.addEventListener("click", () => {
      const tpl = CURVE_TEMPLATES[btn.dataset.curveTemplate];
      if (!tpl) return;
      currentCustomCurve = sanitizeCustomCurve(tpl);
      currentCustomCurveEnabled = true;
      currentRacePreset = "custom";
      applyRaceSettingsToUi({ preset: "custom", custom_curve_enabled: true, custom_curve: currentCustomCurve }, false);
      pushRaceSettings(true, "custom");
    });
  }

  if (els.btnCurveReset) {
    els.btnCurveReset.addEventListener("click", () => {
      currentCustomCurve = [...DEFAULT_CUSTOM_CURVE];
      currentCustomCurveEnabled = true;
      currentRacePreset = "custom";
      applyRaceSettingsToUi({ preset: "custom", custom_curve_enabled: true, custom_curve: currentCustomCurve }, false);
      pushRaceSettings(true, "custom");
    });
  }

  if (els.btnPresetSave) {
    els.btnPresetSave.addEventListener("click", async () => {
      const name = (els.inputPresetName?.value || "").trim();
      if (!name) {
        setPresetFeedback("Enter a name for the profile.", true);
        els.inputPresetName?.focus();
        return;
      }
      const payload = { ...collectRacePayload(), name };
      delete payload.preset;
      const res = await postJson("/api/race-presets", payload);
      if (res && res.ok && res.preset) {
        renderCustomPresets(res.presets);
        applyRaceSettingsToUi({ ...res.preset, preset: res.preset.id }, false);
        pushRaceSettings(true, res.preset.id);
        setPresetFeedback(`Kaydedildi: ${res.preset.name}`);
      } else {
        setPresetFeedback("Could not save the profile.", true);
      }
    });
  }

  if (els.btnPresetUpdate) {
    els.btnPresetUpdate.addEventListener("click", async () => {
      const activeCustom = findCustomPreset(currentRacePreset);
      if (!activeCustom) return;
      const name = (els.inputPresetName?.value || "").trim() || activeCustom.name;
      const payload = { ...collectRacePayload(), id: activeCustom.id, name };
      delete payload.preset;
      const res = await postJson("/api/race-presets", payload);
      if (res && res.ok && res.preset) {
        renderCustomPresets(res.presets);
        applyRaceSettingsToUi({ ...res.preset, preset: res.preset.id }, false);
        pushRaceSettings(true, res.preset.id);
        setPresetFeedback(`Updated: ${res.preset.name}`);
      }
    });
  }

  if (els.btnPresetDelete) {
    els.btnPresetDelete.addEventListener("click", async () => {
      const activeCustom = findCustomPreset(currentRacePreset);
      if (!activeCustom) return;
      const res = await fetch(`/api/race-presets/${encodeURIComponent(activeCustom.id)}`, { method: "DELETE" });
      const data = await res.json();
      if (data && Array.isArray(data.presets)) {
        renderCustomPresets(data.presets);
        applyRaceSettingsToUi({ preset: "custom" }, false);
        pushRaceSettings(true, "custom");
        if (els.inputPresetName) els.inputPresetName.value = "";
        setPresetFeedback(`Deleted: ${activeCustom.name}`);
      }
    });
  }

  if (els.btnPresetExport) {
    els.btnPresetExport.addEventListener("click", async () => {
      const activeCustom = findCustomPreset(currentRacePreset);
      const payload = {
        ...collectRacePayload(),
        name: (els.inputPresetName?.value || "").trim() || activeCustom?.name || "VeloDeck Profile",
      };
      delete payload.preset;
      const jsonStr = JSON.stringify(payload, null, 2);
      try {
        if (navigator.clipboard && navigator.clipboard.writeText) {
          await navigator.clipboard.writeText(jsonStr);
        } else {
          const tmp = document.createElement("textarea");
          tmp.value = jsonStr;
          document.body.appendChild(tmp);
          tmp.select();
          document.execCommand("copy");
          tmp.remove();
        }
        setPresetFeedback("Profile JSON copied to clipboard.");
      } catch {
        if (els.presetImportBox && els.inputPresetJson) {
          els.presetImportBox.hidden = false;
          els.inputPresetJson.value = jsonStr;
          setPresetFeedback("JSON printed below; you can copy it.");
        }
      }
    });
  }

  if (els.btnPresetImport && els.presetImportBox) {
    els.btnPresetImport.addEventListener("click", () => {
      els.presetImportBox.hidden = !els.presetImportBox.hidden;
      if (!els.presetImportBox.hidden) {
        els.inputPresetJson?.focus();
      }
    });
  }

  if (els.btnPresetImportApply) {
    els.btnPresetImportApply.addEventListener("click", async () => {
      const raw = (els.inputPresetJson?.value || "").trim();
      if (!raw) return;
      try {
        const parsed = JSON.parse(raw);
        if (!parsed || typeof parsed !== "object" || Array.isArray(parsed)) {
          throw new Error("invalid");
        }
        const payload = {
          ...parsed,
          name: String(parsed.name || "Imported").trim().slice(0, 28) || "Imported",
        };
        delete payload.id;
        const res = await postJson("/api/race-presets", payload);
        if (res && res.ok && res.preset) {
          renderCustomPresets(res.presets);
          applyRaceSettingsToUi({ ...res.preset, preset: res.preset.id }, false);
          pushRaceSettings(true, res.preset.id);
          els.presetImportBox.hidden = true;
          if (els.inputPresetJson) els.inputPresetJson.value = "";
          setPresetFeedback(`Imported: ${res.preset.name}`);
        } else {
          setPresetFeedback("Could not import the profile.", true);
        }
      } catch {
        setPresetFeedback("Invalid JSON.", true);
      }
    });
  }

  if (els.toggleTelemetry) {
    els.toggleTelemetry.addEventListener("change", () => {
      postJson("/api/telemetry/config", { enabled: Boolean(els.toggleTelemetry.checked), port: 5300 });
    });
  }

  if (els.btnRelaunchAdmin) {
    els.btnRelaunchAdmin.addEventListener("click", async () => {
      els.btnRelaunchAdmin.disabled = true;
      try {
        const res = await postJson("/api/admin/relaunch-elevated", {});
        if (els.inputError) {
          els.inputError.textContent = res.message || "";
          els.inputError.classList.toggle("err", !res.ok);
        }
      } catch {
        if (els.inputError) {
          els.inputError.textContent = "Could not request Administrator relaunch.";
          els.inputError.classList.add("err");
        }
      } finally {
        els.btnRelaunchAdmin.disabled = false;
      }
    });
  }

  if (els.btnCheckUpdate) {
    els.btnCheckUpdate.addEventListener("click", async () => {
      els.btnCheckUpdate.disabled = true;
      els.btnCheckUpdate.textContent = "Checking...";
      try {
        const res = await fetch("/api/update/check");
        const data = await res.json();
        els.updateBanner.hidden = false;
        if (els.linkReleaseNotes && data.release_url) {
          els.linkReleaseNotes.href = data.release_url;
        }
        if (!data.ok) {
          els.updateBannerText.textContent = data.error || "Could not check for updates.";
          els.btnApplyPcUpdate.hidden = true;
        } else if (data.update_available) {
          els.updateBannerText.textContent = `New version available: v${data.latest_version} (current: v${data.current_version})`;
          pendingPcUpdateUrl = data.pc_update_url || "";
          pendingPcChecksumsUrl = data.checksums_url || "";
          els.btnApplyPcUpdate.hidden = !pendingPcUpdateUrl;
        } else {
          els.updateBannerText.textContent = `VeloDeck is up to date (v${data.current_version}).`;
          pendingPcUpdateUrl = "";
          pendingPcChecksumsUrl = "";
          els.btnApplyPcUpdate.hidden = true;
        }
      } catch {
        els.updateBanner.hidden = false;
        els.updateBannerText.textContent = "Could not reach GitHub.";
        els.btnApplyPcUpdate.hidden = true;
      } finally {
        els.btnCheckUpdate.disabled = false;
        els.btnCheckUpdate.textContent = "Update";
      }
    });
  }

  if (els.btnApplyPcUpdate) {
    els.btnApplyPcUpdate.addEventListener("click", async () => {
      if (!pendingPcUpdateUrl) return;
      els.btnApplyPcUpdate.disabled = true;
      els.updateBannerText.textContent = "Downloading update...";
      const pollId = setInterval(async () => {
        try {
          const progRes = await fetch("/api/update/progress");
          const prog = await progRes.json();
          if (prog && prog.message && prog.state !== "idle") {
            els.updateBannerText.textContent = prog.message;
          }
        } catch {
          // ignore transient poll error while server restarts
        }
      }, 350);
      try {
        const res = await postJson("/api/update/apply-pc", {
          download_url: pendingPcUpdateUrl,
          checksums_url: pendingPcChecksumsUrl,
        });
        els.updateBannerText.textContent = res.message || "Update complete.";
        if (res.ok) {
          els.btnApplyPcUpdate.hidden = true;
        }
      } catch {
        els.updateBannerText.textContent = "Could not apply the update.";
      } finally {
        clearInterval(pollId);
        els.btnApplyPcUpdate.disabled = false;
      }
    });
  }

  if (els.btnDismissUpdate) {
    els.btnDismissUpdate.addEventListener("click", () => {
      els.updateBanner.hidden = true;
    });
  }

  function pushRaceSettings(immediate = false, presetOverride = null) {
    raceSyncLockUntil = Date.now() + 500;
    clearTimeout(raceSettingsDebounce);
    const send = () => postJson("/api/race-settings", collectRacePayload(presetOverride));
    if (immediate) {
      send();
    } else {
      raceSettingsDebounce = setTimeout(send, 90);
    }
  }

  for (const btn of els.presetBtns) {
    btn.addEventListener("click", () => {
      const id = btn.dataset.preset;
      const preset = RACE_PRESETS[id];
      if (!preset) return;
      const merged = {
        preset: id,
        ...preset,
        invert: Boolean(els.toggleRaceInvert.checked),
      };
      applyRaceSettingsToUi(merged, false);
      pushRaceSettings(true, id);
    });
  }

  for (const btn of els.pedalModeBtns) {
    btn.addEventListener("click", () => {
      currentPedalMode = btn.dataset.pedalMode || "analog_up";
      applyRaceSettingsToUi({ pedal_mode: currentPedalMode }, false);
      pushRaceSettings(true);
    });
  }

  if (els.btnPedalStepAdd && els.inputPedalStep) {
    const addStep = () => {
      const val = Math.round(Number(els.inputPedalStep.value));
      if (!Number.isFinite(val) || val < 5 || val > 100) return;
      currentPedalSteps = sanitizePedalSteps([...currentPedalSteps, val]);
      els.inputPedalStep.value = "";
      renderPedalStepsUi();
      pushRaceSettings(true);
    };
    els.btnPedalStepAdd.addEventListener("click", addStep);
    els.inputPedalStep.addEventListener("keydown", (e) => {
      if (e.key === "Enter") {
        e.preventDefault();
        addStep();
      }
    });
  }

  for (const btn of els.pedalPresetBtns) {
    btn.addEventListener("click", () => {
      const parts = (btn.dataset.pedalPreset || "").split(",").map(Number);
      currentPedalSteps = sanitizePedalSteps(parts);
      renderPedalStepsUi();
      pushRaceSettings(true);
    });
  }

  for (const btn of els.raceLayoutBtns) {
    btn.addEventListener("click", () => {
      currentRaceLayout = btn.dataset.raceLayout || "forza";
      applyRaceSettingsToUi({ layout: currentRaceLayout }, false);
      pushRaceSettings(true);
    });
  }

  els.toggleRaceInvert.addEventListener("change", () => {
    pushRaceSettings(true);
  });

  const raceSliderBindings = [
    [els.sliderRaceSens, els.labelRaceSens, (v) => `${v.toFixed(2)}x`],
    [els.sliderRaceAngle, els.labelRaceAngle, (v) => `${Math.round(v)}°`],
    [els.sliderRaceDeadzone, els.labelRaceDeadzone, (v) => `%${Math.round(v)}`],
    [els.sliderRaceLinearity, els.labelRaceLinearity, (v) => v.toFixed(2)],
    [els.sliderRaceSmoothing, els.labelRaceSmoothing, (v) => `%${Math.round(v)}`],
  ];

  for (const [slider, label, fmt] of raceSliderBindings) {
    slider.addEventListener("input", () => {
      currentRacePreset = "custom";
      if (slider === els.sliderRaceLinearity) {
        currentCustomCurveEnabled = false;
      }
      applyRaceSettingsToUi({ preset: "custom" }, false);
      if (slider === els.sliderRaceAngle) {
        currentMaxAngle = Number(slider.value);
      }
      syncSliderUi(slider, label, fmt(Number(slider.value)));
      pushRaceSettings(false, "custom");
    });
  }

  if (!supportsAccentColor) {
    [
      els.sliderMouse,
      els.sliderScroll,
      els.sliderRaceSens,
      els.sliderRaceAngle,
      els.sliderRaceDeadzone,
      els.sliderRaceLinearity,
      els.sliderRaceSmoothing,
    ].forEach((el) => syncSliderUi(el, null, el.getAttribute("aria-valuetext") || el.value));
  }

  function startCamPreview() {
    if (previewTimer) return;
    previewTimer = setInterval(() => {
      const img = new Image();
      img.onload = () => {
        els.camPreviewImg.src = img.src;
        els.camPreviewImg.hidden = false;
        els.camPreviewEmpty.hidden = true;
      };
      img.src = `/api/camera/preview.jpg?t=${Date.now()}`;
    }, 200);
  }

  function stopCamPreview() {
    clearInterval(previewTimer);
    previewTimer = null;
    els.camPreviewImg.hidden = true;
    els.camPreviewEmpty.hidden = false;
  }

  els.toggleCamPreview.addEventListener("change", () => {
    if (!els.toggleCamPreview.checked) {
      stopCamPreview();
    }
  });

  function formatBytes(bytes) {
    const n = Number(bytes || 0);
    if (n >= 1024 * 1024 * 1024) return `${(n / (1024 * 1024 * 1024)).toFixed(2)} GB`;
    if (n >= 1024 * 1024) return `${(n / (1024 * 1024)).toFixed(1)} MB`;
    if (n >= 1024) return `${Math.round(n / 1024)} KB`;
    return `${n} B`;
  }

  function setPhoneFeedback(text, isErr = false) {
    els.phoneFilesFeedback.textContent = text || "";
    els.phoneFilesFeedback.classList.toggle("err", Boolean(isErr));
  }

  function renderPhoneRoots() {
    els.phoneRoots.replaceChildren();
    for (const root of phoneFsRoots) {
      const btn = document.createElement("button");
      btn.type = "button";
      btn.className = "chip-btn";
      const active = phoneFsPath && root.path && phoneFsPath.toLowerCase() === root.path.toLowerCase();
      btn.setAttribute("aria-pressed", String(Boolean(active)));
      btn.textContent = root.label || root.path;
      btn.addEventListener("click", () => loadPhoneFiles(root.path));
      els.phoneRoots.appendChild(btn);
    }
  }

  function renderPhoneEntries() {
    const query = (els.inputPhoneFilter.value || "").trim().toLowerCase();
    const filtered = query
      ? phoneFsEntries.filter((e) => (e.name || "").toLowerCase().includes(query))
      : phoneFsEntries;

    els.phoneFileList.replaceChildren();
    if (!phoneConnected) {
      const msg = document.createElement("span");
      msg.className = "muted";
      msg.textContent = "Phone is not connected.";
      els.phoneFileList.appendChild(msg);
      return;
    }
    if (filtered.length === 0) {
      const msg = document.createElement("span");
      msg.className = "muted";
      msg.textContent = query ? "No files match your search." : "This folder is empty.";
      els.phoneFileList.appendChild(msg);
      return;
    }

    for (const entry of filtered) {
      const row = document.createElement("div");
      row.className = "phone-file-row";

      const main = document.createElement("div");
      main.className = "phone-file-main";

      const kind = document.createElement("span");
      kind.className = entry.is_dir ? "phone-file-kind is-dir" : "phone-file-kind";
      kind.textContent = entry.is_dir ? "FOLDER" : (entry.name.split(".").pop() || "FILE").slice(0, 6).toUpperCase();

      const meta = document.createElement("div");
      meta.className = "phone-file-meta";

      const nameEl = document.createElement("span");
      nameEl.className = "phone-file-name";
      nameEl.textContent = entry.name;

      const subEl = document.createElement("span");
      subEl.className = "phone-file-sub tabular";
      subEl.textContent = entry.is_dir ? "Tap to open" : formatBytes(entry.size);

      meta.append(nameEl, subEl);
      main.append(kind, meta);

      const actionBtn = document.createElement("button");
      actionBtn.type = "button";
      actionBtn.className = entry.is_dir ? "btn btn-secondary btn-sm" : "btn btn-primary btn-sm";
      actionBtn.textContent = entry.is_dir ? "Open" : "Download to PC";
      actionBtn.addEventListener("click", () => {
        if (entry.is_dir) {
          loadPhoneFiles(entry.path);
        } else {
          pullPhoneFile(entry);
        }
      });

      if (entry.is_dir) {
        main.style.cursor = "pointer";
        main.addEventListener("click", () => loadPhoneFiles(entry.path));
      }

      row.append(main, actionBtn);
      els.phoneFileList.appendChild(row);
    }
  }

  async function loadPhoneFiles(path = "") {
    if (!phoneConnected) {
      els.phonePermBox.hidden = true;
      renderPhoneEntries();
      return;
    }
    setPhoneFeedback("Reading phone folder...");
    els.phonePermBox.hidden = true;
    try {
      const q = path ? `?path=${encodeURIComponent(path)}` : "";
      const res = await fetch(`/api/phone-files/list${q}`);
      const data = await res.json();
      if (!data.ok) {
        if (data.needs_permission) {
          els.phonePermBox.hidden = false;
          els.phoneFsBadge.textContent = "Waiting for Permission";
          els.phoneFsBadge.className = "badge badge-amber";
          setPhoneFeedback("File access permission is required on the phone.", true);
        } else {
          setPhoneFeedback(data.error || "Could not read the phone folder.", true);
        }
        return;
      }
      phoneFsLoadedForConn = true;
      phoneFsPath = data.path || "";
      phoneFsParent = data.parent || "";
      phoneFsRoots = Array.isArray(data.roots) ? data.roots : [];
      phoneFsEntries = Array.isArray(data.entries) ? data.entries : [];
      els.phoneFsBadge.textContent = "Access Ready";
      els.phoneFsBadge.className = "badge badge-ok";
      els.phonePath.textContent = phoneFsPath || "/";
      els.btnPhoneUp.disabled = !phoneFsParent;
      setPhoneFeedback("");
      renderPhoneRoots();
      renderPhoneEntries();
    } catch {
      setPhoneFeedback("An error occurred while reading the phone folder.", true);
    }
  }

  async function pullPhoneFile(entry) {
    if (!phoneConnected) return;
    els.phoneTransferBox.dataset.clientBusy = "1";
    els.phoneTransferBox.hidden = false;
    els.phoneTransferLabel.textContent = `Downloading to PC: ${entry.name}`;
    els.phoneTransferProgress.removeAttribute("value");
    els.phoneTransferPct.textContent = "";
    setPhoneFeedback(`Downloading: ${entry.name}...`);
    try {
      const data = await postJson("/api/phone-files/pull", { path: entry.path });
      if (!data.ok) {
        if (data.needs_permission) {
          els.phonePermBox.hidden = false;
        }
        setPhoneFeedback(data.error || "Download failed.", true);
        return;
      }
      lastPulledPath = data.path || "";
      els.btnPhoneOpenLast.hidden = !lastPulledPath;
      setPhoneFeedback(`Downloaded to Downloads\\VeloDeck: ${data.name} (${formatBytes(data.size)})`);
    } catch {
      setPhoneFeedback("Connection error while downloading the file.", true);
    } finally {
      delete els.phoneTransferBox.dataset.clientBusy;
      els.phoneTransferBox.hidden = true;
    }
  }

  async function pushFilesToPhone(fileList) {
    const files = Array.from(fileList || []);
    if (!files.length || !phoneConnected) return;
    els.phoneTransferBox.dataset.clientBusy = "1";
    els.phoneTransferBox.hidden = false;
    try {
      for (const file of files) {
        els.phoneTransferLabel.textContent = `Sending to phone: ${file.name}`;
        els.phoneTransferProgress.removeAttribute("value");
        els.phoneTransferPct.textContent = formatBytes(file.size);
        setPhoneFeedback(`Sending to phone: ${file.name}...`);
        const dirEnc = encodeURIComponent(phoneFsPath || "");
        const nameEnc = encodeURIComponent(file.name);
        const res = await fetch(`/api/phone-files/push?dir=${dirEnc}&name=${nameEnc}`, {
          method: "POST",
          body: file,
        });
        const data = await res.json();
        if (!data.ok) {
          if (data.needs_permission) {
            els.phonePermBox.hidden = false;
          }
          setPhoneFeedback(data.error || `Could not send: ${file.name}`, true);
          return;
        }
        setPhoneFeedback(`Sent to phone: ${data.name || file.name}`);
      }
      await loadPhoneFiles(phoneFsPath || "");
    } catch {
      setPhoneFeedback("Error while sending the file to the phone.", true);
    } finally {
      delete els.phoneTransferBox.dataset.clientBusy;
      els.phoneTransferBox.hidden = true;
    }
  }

  els.btnPhoneRefresh.addEventListener("click", () => loadPhoneFiles(phoneFsPath || ""));
  els.btnPhonePermRetry.addEventListener("click", () => loadPhoneFiles(phoneFsPath || ""));
  els.btnPhoneUp.addEventListener("click", () => {
    if (phoneFsParent) loadPhoneFiles(phoneFsParent);
  });
  els.inputPhoneFilter.addEventListener("input", renderPhoneEntries);
  els.btnPhoneOpenDl.addEventListener("click", () => postJson("/api/phone-files/open-downloads"));
  els.btnPhoneOpenLast.addEventListener("click", () => {
    if (lastPulledPath) {
      postJson("/api/phone-files/open-local", { path: lastPulledPath });
    }
  });
  els.btnPhoneUpload.addEventListener("click", () => els.inputPhoneUpload.click());
  els.inputPhoneUpload.addEventListener("change", () => {
    if (els.inputPhoneUpload.files && els.inputPhoneUpload.files.length) {
      pushFilesToPhone(els.inputPhoneUpload.files);
      els.inputPhoneUpload.value = "";
    }
  });

  ["dragenter", "dragover"].forEach((evt) => {
    els.phoneDropzone.addEventListener(evt, (e) => {
      e.preventDefault();
      els.phoneDropzone.classList.add("drag-over");
    });
  });
  ["dragleave", "drop"].forEach((evt) => {
    els.phoneDropzone.addEventListener(evt, (e) => {
      e.preventDefault();
      els.phoneDropzone.classList.remove("drag-over");
    });
  });
  els.phoneDropzone.addEventListener("drop", (e) => {
    if (e.dataTransfer && e.dataTransfer.files && e.dataTransfer.files.length) {
      pushFilesToPhone(e.dataTransfer.files);
    }
  });

  function connectDashboardWs() {
    const proto = location.protocol === "https:" ? "wss:" : "ws:";
    const ws = new WebSocket(`${proto}//${location.host}/ws/dashboard`);
    ws.onmessage = (evt) => {
      try {
        applyStatus(JSON.parse(evt.data));
      } catch {
        // ignore malformed telemetry
      }
    };
    ws.onclose = () => setTimeout(connectDashboardWs, 1000);
  }

  function renderAudioMixer(state) {
    if (!els.mixerList || !els.mixerStatusBadge) return;
    if (!state || !state.available) {
      els.mixerStatusBadge.textContent = "Unavailable";
      els.mixerStatusBadge.className = "badge badge-amber";
      const msg = document.createElement("span");
      msg.className = "muted";
      msg.textContent = "Could not access Windows audio sessions.";
      els.mixerList.replaceChildren(msg);
      return;
    }

    const sessions = Array.isArray(state.sessions) ? state.sessions : [];
    els.mixerStatusBadge.textContent = `${sessions.length} apps`;
    els.mixerStatusBadge.className = "badge badge-ok";

    const rows = [];
    const buildRow = (id, name, vol, muted, active, isMaster) => {
      const row = document.createElement("div");
      row.className = isMaster ? "mixer-row is-master" : "mixer-row";

      const meta = document.createElement("div");
      meta.className = "mixer-app-meta";
      const dot = document.createElement("span");
      dot.className = active || isMaster ? "mixer-dot active" : "mixer-dot";
      const title = document.createElement("span");
      title.className = "mixer-app-name";
      title.textContent = name;
      meta.append(dot, title);

      const slider = document.createElement("input");
      slider.type = "range";
      slider.min = "0";
      slider.max = "100";
      slider.step = "1";
      slider.value = String(Math.round((vol || 0) * 100));
      slider.setAttribute("aria-label", `${name} volume`);

      const pct = document.createElement("span");
      pct.className = "mixer-pct tabular";
      pct.textContent = muted ? "MUTED" : `%${slider.value}`;

      const muteBtn = document.createElement("button");
      muteBtn.type = "button";
      muteBtn.className = muted ? "btn btn-primary btn-sm" : "btn btn-secondary btn-sm";
      muteBtn.textContent = muted ? "Open" : "Mute";

      let sendDebounce = null;
      slider.addEventListener("pointerdown", () => { mixerDraggingId = id; });
      slider.addEventListener("input", () => {
        pct.textContent = `%${slider.value}`;
        clearTimeout(sendDebounce);
        sendDebounce = setTimeout(() => {
          const url = isMaster ? "/api/audio/master" : "/api/audio/app";
          const payload = isMaster
            ? { volume: Number(slider.value) / 100 }
            : { id, volume: Number(slider.value) / 100 };
          postJson(url, payload).catch(() => {});
        }, 60);
      });
      const finishSlider = () => {
        mixerDraggingId = null;
        clearTimeout(sendDebounce);
        const url = isMaster ? "/api/audio/master" : "/api/audio/app";
        const payload = isMaster
          ? { volume: Number(slider.value) / 100 }
          : { id, volume: Number(slider.value) / 100 };
        postJson(url, payload).then(renderAudioMixer).catch(() => {});
      };
      slider.addEventListener("change", finishSlider);
      slider.addEventListener("pointerup", () => { mixerDraggingId = null; });

      muteBtn.addEventListener("click", () => {
        const url = isMaster ? "/api/audio/master" : "/api/audio/app";
        const payload = isMaster ? { muted: !muted } : { id, muted: !muted };
        postJson(url, payload).then(renderAudioMixer).catch(() => {});
      });

      row.append(meta, slider, pct, muteBtn);
      return row;
    };

    const m = state.master || { volume: 1, muted: false };
    rows.push(buildRow("master", "Master Volume (PC)", m.volume, Boolean(m.muted), true, true));
    for (const s of sessions) {
      rows.push(buildRow(s.id, s.name, s.volume, Boolean(s.muted), Boolean(s.active), false));
    }
    els.mixerList.replaceChildren(...rows);
  }

  async function loadAudioMixer() {
    if (mixerDraggingId) return;
    try {
      const res = await fetch("/api/audio/sessions");
      const data = await res.json();
      if (!mixerDraggingId) {
        renderAudioMixer(data);
      }
    } catch {
      // ignore transient error
    }
  }

  if (els.btnMixerRefresh) {
    els.btnMixerRefresh.addEventListener("click", loadAudioMixer);
  }

  mixerTimer = setInterval(() => {
    if (els.tabTouchpad && els.tabTouchpad.getAttribute("aria-selected") === "true" && !mixerDraggingId) {
      loadAudioMixer();
    }
  }, 3000);

  async function loadPcMediaOutputs() {
    if (!els.selectPhoneMicOutput) return;
    try {
      const res = await fetch("/api/pc-media/outputs");
      const data = await res.json();
      const opts = [
        { value: "-1", label: "Default Windows Output" },
        ...(data.outputs || []).map((o) => ({
          value: String(o.index),
          label: o.is_virtual_cable ? `${o.name} (Virtual Cable)` : o.name,
        })),
      ];
      els.selectPhoneMicOutput.replaceChildren(
        ...opts.map((o) => {
          const el = document.createElement("option");
          el.value = o.value;
          el.textContent = o.label;
          return el;
        })
      );
      if (data.selected_index !== undefined) {
        const selected = String(data.selected_index);
        if (opts.some((o) => o.value === selected)) {
          els.selectPhoneMicOutput.value = selected;
        }
      }
    } catch {
      // ignore transient error
    }
  }

  if (els.togglePcMediaAllow) {
    els.togglePcMediaAllow.addEventListener("change", () => {
      postJson("/api/pc-media/permission", { allowed: Boolean(els.togglePcMediaAllow.checked) })
        .catch(() => {});
    });
  }

  const stopAllPcMedia = () => postJson("/api/pc-media/stop", {}).catch(() => {});
  if (els.btnPcMediaStop) {
    els.btnPcMediaStop.addEventListener("click", stopAllPcMedia);
  }
  if (els.btnMediaStopGlobal) {
    els.btnMediaStopGlobal.addEventListener("click", stopAllPcMedia);
  }

  if (els.selectPhoneMicOutput) {
    els.selectPhoneMicOutput.addEventListener("change", () => {
      const idx = Number.parseInt(els.selectPhoneMicOutput.value, 10);
      postJson("/api/pc-media/output", { index: Number.isNaN(idx) ? -1 : idx })
        .catch(() => {});
    });
  }

  fetch("/api/status")
    .then((r) => r.json())
    .then(applyStatus)
    .catch(() => {});
  loadPcMediaOutputs();
  refreshAdbDevices();
  connectDashboardWs();

  // ---- YouTube Playlist & Music Sync ----
  let musicState = null;
  let musicEditingId = "";
  let musicFilter = "missing";
  let musicPollTimer = null;
  let musicSettingsInitialized = false;

  function setMusicFeedback(el, text, isError = false) {
    if (!el) return;
    el.textContent = text || "";
    el.classList.toggle("err", Boolean(isError && text));
  }

  function showMusicDrawer(drawer, open) {
    if (!drawer) return;
    drawer.hidden = !open;
  }

  function fillMusicForm(profile) {
    if (!profile) {
      musicEditingId = "";
      els.musicFormTitle.textContent = "New Playlist";
      els.btnMusicDelete.hidden = true;
      els.inputMusicName.value = "";
      els.inputMusicUrl.value = "";
      const dirs = (musicState && musicState.music_dirs) || [];
      els.inputMusicLocalDir.value = dirs.length ? dirs[0].path : "";
      els.inputMusicPhoneDir.value = "/storage/emulated/0/Music";
      els.selectMusicFormat.value = "mp3";
      els.toggleMusicOrder.checked = true;
      els.toggleMusicM3u8.checked = true;
      return;
    }
    musicEditingId = profile.id || "";
    els.musicFormTitle.textContent = `Edit: ${profile.name || "Untitled"}`;
    els.btnMusicDelete.hidden = !musicEditingId;
    els.inputMusicName.value = profile.name || "";
    els.inputMusicUrl.value = profile.url || "";
    els.inputMusicLocalDir.value = profile.local_dir || "";
    els.inputMusicPhoneDir.value = profile.phone_dir || "/storage/emulated/0/Music";
    els.selectMusicFormat.value = profile.audio_format || "mp3";
    els.toggleMusicOrder.checked = profile.sync_order !== false;
    els.toggleMusicM3u8.checked = profile.write_m3u8 !== false;
  }

  function renderMusicDirChips(dirs) {
    if (!els.musicDirChips) return;
    els.musicDirChips.replaceChildren(
      ...(dirs || []).map((d) => {
        const btn = document.createElement("button");
        btn.type = "button";
        btn.className = "btn btn-secondary btn-sm";
        btn.textContent = d.label;
        btn.title = d.path;
        btn.addEventListener("click", () => {
          els.inputMusicLocalDir.value = d.path;
          const folderName = d.label || "";
          if (
            folderName &&
            folderName.toLowerCase() !== "music" &&
            (!els.inputMusicPhoneDir.value || els.inputMusicPhoneDir.value.trim() === "/storage/emulated/0/Music")
          ) {
            els.inputMusicPhoneDir.value = `/storage/emulated/0/Music/${folderName}`;
          }
        });
        return btn;
      })
    );
  }

  function renderMusicProfiles(profiles, activeId) {
    if (!els.musicProfileList) return;
    if (!profiles || !profiles.length) {
      const msg = document.createElement("span");
      msg.className = "muted";
      msg.textContent = "No playlists saved yet — fill in the form below to get started.";
      els.musicProfileList.replaceChildren(msg);
      return;
    }
    els.musicProfileList.replaceChildren(
      ...profiles.map((p) => {
        const btn = document.createElement("button");
        btn.type = "button";
        btn.className = p.id === activeId ? "music-profile-chip is-active" : "music-profile-chip";
        const sum = p.last_summary || {};
        const suffix = typeof sum.missing_count === "number" && sum.missing_count > 0
          ? ` (${sum.missing_count} missing)`
          : "";
        btn.textContent = `${p.name}${suffix}`;
        btn.addEventListener("click", async () => {
          try {
            const res = await postJson("/api/playlist/select", { id: p.id });
            if (res.ok && res.status) {
              showMusicDrawer(els.musicSettingsDrawer, false);
              applyMusicStatus(res.status, true);
            }
          } catch {
            setMusicFeedback(els.musicFormFeedback, "Could not select playlist.", true);
          }
        });
        return btn;
      })
    );
  }

  function renderMusicPhoneSummary(plan) {
    if (!els.musicPhoneSummary) return;
    if (!plan) {
      els.musicPhoneSummary.hidden = true;
      return;
    }
    els.musicPhoneSummary.hidden = false;
    els.musicPhoneSummary.classList.toggle(
      "has-warning",
      Boolean(plan.renamed_conflict_count || plan.phone_list_truncated || plan.subfolder_hint || plan.existing_phone_dupe_groups)
    );
    const lines = [
      `Phone folder: ${plan.phone_dir} (${plan.phone_file_count} files on phone, ${plan.local_count} unique on PC)`,
      `Will send: ${plan.to_push_count} file(s) (${formatBytes(plan.to_push_bytes || 0)}) · Already synced: ${plan.already_exact_count}`,
    ];
    if (plan.subfolder_hint) {
      lines.push(`Warning: Found matching subfolder ${plan.subfolder_hint} inside ${plan.phone_dir}. Use that subfolder in Settings to avoid duplicates.`);
    }
    if (plan.skipped_local_dupe_count > 0) {
      lines.push(`Skipped ${plan.skipped_local_dupe_count} duplicate file(s) on PC with matching YouTube ID.`);
    }
    if (plan.existing_phone_dupe_groups > 0) {
      lines.push(`Detected ${plan.existing_phone_dupe_groups} duplicate song group(s) already inside ${plan.phone_dir}.`);
    }
    if (plan.renamed_conflict_count > 0) {
      lines.push(
        `${plan.renamed_conflict_count} song(s) already exist on the phone with old numbers. ` +
        (plan.skip_renamed_matches
          ? "Skipping them to avoid duplicates. Clear the old copies (or pick a new folder) for clean ordering."
          : "They will be sent with new numbers, creating duplicates on the phone.")
      );
    }
    if (plan.phone_list_truncated) {
      lines.push("Note: Phone folder listing is capped at 500 entries.");
    }
    els.musicPhoneSummary.replaceChildren(
      ...lines.map((txt) => {
        const div = document.createElement("div");
        div.textContent = txt;
        return div;
      })
    );
  }

  function renderMusicTrackRow(indexText, title, subText, badgeText, badgeClass) {
    const row = document.createElement("div");
    row.className = "phone-file-row";
    const main = document.createElement("div");
    main.className = "phone-file-main";
    const kind = document.createElement("span");
    kind.className = "phone-file-kind tabular";
    kind.textContent = indexText;
    const meta = document.createElement("div");
    meta.className = "phone-file-meta";
    const nameEl = document.createElement("span");
    nameEl.className = "phone-file-name";
    nameEl.textContent = title;
    const subEl = document.createElement("span");
    subEl.className = "phone-file-sub";
    subEl.textContent = subText;
    meta.append(nameEl, subEl);
    main.append(kind, meta);
    const badge = document.createElement("span");
    badge.className = `music-track-badge ${badgeClass}`;
    badge.textContent = badgeText;
    row.append(main, badge);
    return row;
  }

  function renderMusicTracks(scan, activeProfile) {
    if (!els.musicTrackList) return;
    const sum = scan || (activeProfile && activeProfile.last_summary && activeProfile.last_summary.total ? activeProfile.last_summary : null);
    if (sum) {
      const missingCount = Number(sum.missing_count || 0);
      const orderCount = Number(sum.order_mismatch_count || 0);
      const dupeCount = Number(sum.duplicate_count || 0);
      els.musicStep1Desc.textContent = `${sum.matched_count || 0}/${sum.total || 0} on PC · ${missingCount} missing` +
        (orderCount > 0 ? ` · ${orderCount} out of order` : "") +
        (dupeCount > 0 ? ` · ${dupeCount} duplicate` : "");
      els.btnMusicSync.textContent = missingCount > 0 ? `Download Missing (${missingCount})` : "Download Missing";
      els.musicStep2Desc.textContent = missingCount > 0
        ? `Ready to download ${missingCount} missing track(s) to PC.`
        : "No missing tracks reported from the last check.";
      els.btnMusicReorder.hidden = !(orderCount > 0);
      els.musicTracksBadge.textContent = `${sum.matched_count || 0}/${sum.total || 0} present · ${missingCount} missing`;
      els.musicTracksBadge.className = missingCount > 0 ? "badge badge-amber" : "badge badge-ok";
    } else {
      els.musicStep1Desc.textContent = "Check which playlist songs are missing or out of order.";
      els.btnMusicSync.textContent = "Download Missing";
      els.musicStep2Desc.textContent = "Saves tagged audio into your PC folder first.";
      els.btnMusicReorder.hidden = true;
      els.musicTracksBadge.textContent = "Not scanned";
      els.musicTracksBadge.className = "badge";
    }

    if (!scan) {
      const empty = document.createElement("span");
      empty.className = "muted";
      empty.textContent = "Click \"Check Missing\" to inspect tracks.";
      els.musicTrackList.replaceChildren(empty);
      return;
    }

    const rows = [];
    if (musicFilter === "dupes") {
      for (const d of scan.duplicates || []) {
        rows.push(renderMusicTrackRow("DUP", d.id, (d.files || []).join("  |  "), `${(d.files || []).length}x`, "is-error"));
      }
    } else if (musicFilter === "extra") {
      for (const ex of scan.extra_local || []) {
        const sub = ex.reason === "no_embedded_id" ? "No embedded YouTube ID" : `YouTube ID ${ex.id} not in playlist`;
        rows.push(renderMusicTrackRow("LOC", ex.name, sub, "Local Only", "is-missing"));
      }
    } else {
      for (const it of scan.items || []) {
        if (musicFilter === "missing" && it.status !== "missing") continue;
        if (musicFilter === "order" && !it.needs_rename) continue;
        if (musicFilter === "present" && it.status !== "present") continue;

        let badge = "Present";
        let cls = "is-present";
        let sub = it.matched_file || "";
        if (it.status === "missing") {
          badge = "Missing";
          cls = "is-missing";
          sub = it.target_name ? `Will save as: ${it.target_name}` : `ID: ${it.id}`;
        } else if (it.status === "unavailable") {
          badge = "Unavailable";
          cls = "is-error";
          sub = "Private or deleted on YouTube";
        } else if (it.needs_rename) {
          badge = "Reorder";
          cls = "is-missing";
          sub = `${it.matched_file} -> ${it.target_name}`;
        } else if (it.matched_by === "title") {
          sub = `${it.matched_file} (matched by title)`;
        }
        rows.push(renderMusicTrackRow(`#${String(it.index).padStart(scan.pad || 2, "0")}`, it.title, sub, badge, cls));
      }
    }

    if (!rows.length) {
      const empty = document.createElement("span");
      empty.className = "muted";
      empty.textContent = "No tracks match this filter.";
      els.musicTrackList.replaceChildren(empty);
      return;
    }
    els.musicTrackList.replaceChildren(...rows);
  }

  function applyMusicStatus(data, forceFillForm = false) {
    musicState = data;
    const tools = data.tools || {};
    if (els.musicYtdlpBadge) {
      els.musicYtdlpBadge.textContent = tools.ytdlp_ready ? "yt-dlp ready" : "yt-dlp missing";
      els.musicYtdlpBadge.className = tools.ytdlp_ready ? "badge badge-ok" : "badge badge-amber";
    }
    if (els.musicFfmpegBadge) {
      els.musicFfmpegBadge.textContent = tools.ffmpeg_ready ? "ffmpeg ready" : "ffmpeg missing";
      els.musicFfmpegBadge.className = tools.ffmpeg_ready ? "badge badge-ok" : "badge badge-amber";
    }
    if (els.musicPhoneBadge) {
      els.musicPhoneBadge.textContent = phoneConnected ? "Connected" : "No Connection";
      els.musicPhoneBadge.className = phoneConnected ? "badge badge-ok" : "badge";
    }

    renderMusicDirChips(data.music_dirs || []);
    const profiles = data.profiles || [];
    const activeId = data.active_id || "";
    renderMusicProfiles(profiles, activeId);
    const activeProfile = profiles.find((p) => p.id === activeId) || null;

    if (!musicSettingsInitialized) {
      musicSettingsInitialized = true;
      showMusicDrawer(els.musicSettingsDrawer, profiles.length === 0);
      fillMusicForm(activeProfile);
    } else if (forceFillForm || (!musicEditingId && activeProfile && !els.inputMusicUrl.value)) {
      fillMusicForm(activeProfile);
    }

    if (activeProfile) {
      els.musicActiveMeta.hidden = false;
      const modeLabel = activeProfile.sync_order !== false ? "Ordered" : "Original names";
      const fmtLabel = String(activeProfile.audio_format || "mp3").toUpperCase();
      els.musicActiveSummary.textContent =
        `${activeProfile.local_dir}  →  ${activeProfile.phone_dir}  (${fmtLabel} · ${modeLabel})`;
    } else {
      els.musicActiveMeta.hidden = true;
    }

    const job = data.job || {};
    const busy = Boolean(job.busy);
    if (els.musicJobBadge) {
      const labelMap = {
        idle: "Idle",
        running: job.action === "phone_push" ? "Sending to phone" : job.action === "scan" ? "Checking" : "Running",
        done: "Done",
        cancelled: "Cancelled",
        error: "Error",
      };
      els.musicJobBadge.textContent = labelMap[job.state] || "Idle";
      els.musicJobBadge.className =
        job.state === "running"
          ? "badge badge-amber"
          : job.state === "done"
            ? "badge badge-ok"
            : job.state === "error"
              ? "badge badge-amber"
              : "badge";
    }
    for (const btn of [els.btnMusicScan, els.btnMusicSync, els.btnMusicReorder, els.btnMusicAddTrack, els.btnMusicPhonePush]) {
      if (btn) btn.disabled = busy;
    }
    if (els.btnMusicCancel) els.btnMusicCancel.hidden = !busy;
    if (els.musicProgressBox) {
      els.musicProgressBox.hidden = !busy;
      if (busy) {
        const doneC = Number(job.done_count || 0);
        const totalC = Number(job.total_count || 0);
        const overallPct = Math.max(0, Math.min(100, Number(job.percent || 0)));
        const countPrefix = totalC > 0 ? `[${Math.min(doneC + 1, totalC)}/${totalC}] ` : "";
        els.musicProgressLabel.textContent = `${countPrefix}${job.message || "Working..."}`;
        els.musicProgressPct.textContent = `${Math.round(overallPct)}%`;
        els.musicProgressBar.value = overallPct;

        const showSub = job.action === "sync" || job.action === "add_track" || job.action === "phone_push";
        els.musicSubProgress.hidden = !showSub;
        if (showSub) {
          const tPct = Math.max(0, Math.min(100, Number(job.track_percent || 0)));
          const bits = [job.stage || "Working..."];
          if (job.track_speed) bits.push(job.track_speed);
          if (job.track_eta) bits.push(`ETA ${job.track_eta}`);
          els.musicTrackStage.textContent = bits.join(" · ");
          els.musicTrackPct.textContent = `${Math.round(tPct)}%`;
          if (job.stage === "Fetching info..." && tPct <= 0) {
            els.musicTrackBar.removeAttribute("value");
          } else {
            els.musicTrackBar.value = tPct;
          }
        }
      }
    }
    if (job.message) {
      setMusicFeedback(els.musicJobFeedback, job.message, job.state === "error");
    }
    if (els.musicLogPre) {
      const logLines = [...(job.logs || [])];
      if ((job.errors || []).length) {
        logLines.push("--- Errors ---", ...(job.errors || []));
        if (els.musicLogsDetails && !busy) els.musicLogsDetails.open = true;
      }
      els.musicLogPre.textContent = logLines.join("\n");
    }

    const scan = data.last_scan && (!activeId || data.last_scan.profile_id === activeId) ? data.last_scan : null;
    renderMusicTracks(scan, activeProfile);
    if (data.last_phone_plan && (!activeId || data.last_phone_plan.profile_id === activeId)) {
      renderMusicPhoneSummary(data.last_phone_plan);
    } else if (els.musicPhoneSummary) {
      els.musicPhoneSummary.hidden = true;
    }

    if (busy && !musicPollTimer) {
      musicPollTimer = setInterval(() => loadMusicStatus(), 350);
    } else if (!busy && musicPollTimer) {
      clearInterval(musicPollTimer);
      musicPollTimer = null;
    }
  }

  async function loadMusicStatus(forceFillForm = false) {
    try {
      const res = await fetch("/api/playlist/status");
      const data = await res.json();
      applyMusicStatus(data, forceFillForm);
    } catch {
      setMusicFeedback(els.musicJobFeedback, "Could not load playlist sync status.", true);
    }
  }

  function currentMusicProfileId() {
    return (musicState && musicState.active_id) || musicEditingId || "";
  }

  if (els.btnMusicNew) {
    els.btnMusicNew.addEventListener("click", () => {
      fillMusicForm(null);
      showMusicDrawer(els.musicTrackDrawer, false);
      showMusicDrawer(els.musicSettingsDrawer, true);
      setMusicFeedback(els.musicFormFeedback, "");
      els.inputMusicName.focus();
    });
  }
  if (els.btnMusicToggleTrack) {
    els.btnMusicToggleTrack.addEventListener("click", () => {
      const open = els.musicTrackDrawer.hidden;
      showMusicDrawer(els.musicSettingsDrawer, false);
      showMusicDrawer(els.musicTrackDrawer, open);
      if (open) els.inputMusicTrackUrl.focus();
    });
  }
  if (els.btnMusicToggleSettings) {
    els.btnMusicToggleSettings.addEventListener("click", () => {
      const open = els.musicSettingsDrawer.hidden;
      showMusicDrawer(els.musicTrackDrawer, false);
      showMusicDrawer(els.musicSettingsDrawer, open);
    });
  }
  if (els.btnMusicCloseSettings) {
    els.btnMusicCloseSettings.addEventListener("click", () => {
      showMusicDrawer(els.musicSettingsDrawer, false);
    });
  }
  if (els.btnMusicSave) {
    els.btnMusicSave.addEventListener("click", async () => {
      setMusicFeedback(els.musicFormFeedback, "");
      try {
        const res = await postJson("/api/playlist/profiles", {
          id: musicEditingId || null,
          name: els.inputMusicName.value.trim() || "Playlist",
          url: els.inputMusicUrl.value.trim(),
          local_dir: els.inputMusicLocalDir.value.trim(),
          phone_dir: els.inputMusicPhoneDir.value.trim() || "/storage/emulated/0/Music",
          audio_format: els.selectMusicFormat.value || "mp3",
          sync_order: Boolean(els.toggleMusicOrder.checked),
          write_m3u8: Boolean(els.toggleMusicM3u8.checked),
        });
        if (!res.ok) {
          setMusicFeedback(els.musicFormFeedback, res.error || "Could not save playlist.", true);
          return;
        }
        showMusicDrawer(els.musicSettingsDrawer, false);
        applyMusicStatus(res.status, true);
        setMusicFeedback(els.musicJobFeedback, `Saved "${res.profile.name}". Click "Check Missing" to compare.`);
      } catch {
        setMusicFeedback(els.musicFormFeedback, "Could not save playlist.", true);
      }
    });
  }
  if (els.btnMusicDelete) {
    els.btnMusicDelete.addEventListener("click", async () => {
      if (!musicEditingId) return;
      try {
        const resp = await fetch(`/api/playlist/profiles/${encodeURIComponent(musicEditingId)}`, { method: "DELETE" });
        const data = await resp.json();
        if (!data.ok) {
          setMusicFeedback(els.musicFormFeedback, data.error || "Delete failed.", true);
          return;
        }
        showMusicDrawer(els.musicSettingsDrawer, (data.status.profiles || []).length === 0);
        applyMusicStatus(data.status, true);
        setMusicFeedback(els.musicJobFeedback, "Playlist removed.");
      } catch {
        setMusicFeedback(els.musicFormFeedback, "Delete failed.", true);
      }
    });
  }
  if (els.btnMusicOpenDir) {
    els.btnMusicOpenDir.addEventListener("click", async () => {
      const path = els.inputMusicLocalDir.value.trim();
      if (!path) return;
      const res = await postJson("/api/playlist/open-dir", { path });
      if (!res.ok) {
        setMusicFeedback(els.musicJobFeedback, res.error || "Could not open folder.", true);
      }
    });
  }
  if (els.btnMusicScan) {
    els.btnMusicScan.addEventListener("click", async () => {
      const id = currentMusicProfileId();
      if (!id) {
        showMusicDrawer(els.musicSettingsDrawer, true);
        setMusicFeedback(els.musicJobFeedback, "Add and save a playlist first.", true);
        return;
      }
      const res = await postJson("/api/playlist/scan", { id });
      setMusicFeedback(els.musicJobFeedback, res.message || res.error, !res.ok);
      if (els.musicTracksDetails) els.musicTracksDetails.open = true;
      loadMusicStatus(false);
    });
  }
  if (els.btnMusicSync) {
    els.btnMusicSync.addEventListener("click", async () => {
      const id = currentMusicProfileId();
      if (!id) {
        showMusicDrawer(els.musicSettingsDrawer, true);
        setMusicFeedback(els.musicJobFeedback, "Add and save a playlist first.", true);
        return;
      }
      const res = await postJson("/api/playlist/sync", {
        id,
        apply_order: Boolean(els.toggleMusicOrder.checked),
      });
      setMusicFeedback(els.musicJobFeedback, res.message || res.error, !res.ok);
      loadMusicStatus(false);
    });
  }
  if (els.btnMusicReorder) {
    els.btnMusicReorder.addEventListener("click", async () => {
      const id = currentMusicProfileId();
      if (!id) return;
      const res = await postJson("/api/playlist/reorder", { id });
      setMusicFeedback(els.musicJobFeedback, res.message || res.error, !res.ok);
      loadMusicStatus(false);
    });
  }
  if (els.btnMusicCancel) {
    els.btnMusicCancel.addEventListener("click", async () => {
      await postJson("/api/playlist/cancel", {});
      loadMusicStatus(false);
    });
  }
  if (els.btnMusicAddTrack) {
    els.btnMusicAddTrack.addEventListener("click", async () => {
      setMusicFeedback(els.musicTrackFeedback, "");
      const url = els.inputMusicTrackUrl.value.trim();
      const localDir = els.inputMusicLocalDir.value.trim();
      if (!url || !localDir) {
        setMusicFeedback(els.musicTrackFeedback, "Enter a song URL and make sure a PC folder is selected.", true);
        return;
      }
      const res = await postJson("/api/playlist/add-track", {
        url,
        local_dir: localDir,
        audio_format: els.selectMusicFormat.value || "mp3",
        profile_id: currentMusicProfileId(),
      });
      setMusicFeedback(els.musicTrackFeedback, res.message || res.error, !res.ok);
      if (res.ok) {
        els.inputMusicTrackUrl.value = "";
        loadMusicStatus(false);
      }
    });
  }
  if (els.btnMusicPhonePreview) {
    els.btnMusicPhonePreview.addEventListener("click", async () => {
      const id = currentMusicProfileId();
      if (!id) {
        showMusicDrawer(els.musicSettingsDrawer, true);
        setMusicFeedback(els.musicPhoneFeedback, "Add and save a playlist first.", true);
        return;
      }
      setMusicFeedback(els.musicPhoneFeedback, "Checking phone folder...");
      try {
        const res = await postJson("/api/playlist/phone-preview", {
          id,
          skip_renamed_matches: Boolean(els.toggleMusicSkipRenamed.checked),
        });
        if (!res.ok) {
          setMusicFeedback(els.musicPhoneFeedback, res.error || "Could not check phone folder.", true);
          return;
        }
        renderMusicPhoneSummary(res.plan);
        setMusicFeedback(els.musicPhoneFeedback, `Ready: ${res.plan.to_push_count} file(s) to send.`);
      } catch {
        setMusicFeedback(els.musicPhoneFeedback, "Could not reach phone.", true);
      }
    });
  }
  if (els.btnMusicPhonePush) {
    els.btnMusicPhonePush.addEventListener("click", async () => {
      const id = currentMusicProfileId();
      if (!id) {
        showMusicDrawer(els.musicSettingsDrawer, true);
        setMusicFeedback(els.musicPhoneFeedback, "Add and save a playlist first.", true);
        return;
      }
      setMusicFeedback(els.musicPhoneFeedback, "Checking phone folder & starting transfer...");
      try {
        const res = await postJson("/api/playlist/phone-push", {
          id,
          skip_renamed_matches: Boolean(els.toggleMusicSkipRenamed.checked),
        });
        if (!res.ok) {
          setMusicFeedback(els.musicPhoneFeedback, res.error || "Phone sync failed.", true);
          return;
        }
        if (res.plan) renderMusicPhoneSummary(res.plan);
        setMusicFeedback(els.musicPhoneFeedback, res.message || "Phone sync started.");
        loadMusicStatus(false);
      } catch {
        setMusicFeedback(els.musicPhoneFeedback, "Phone sync failed.", true);
      }
    });
  }
  for (const btn of els.musicFilterBtns) {
    btn.addEventListener("click", () => {
      musicFilter = btn.dataset.musicFilter || "missing";
      for (const other of els.musicFilterBtns) {
        other.classList.toggle("is-active", other === btn);
      }
      const activeId = currentMusicProfileId();
      const activeProfile = (musicState && musicState.profiles || []).find((p) => p.id === activeId) || null;
      const scan = musicState && musicState.last_scan && (!activeId || musicState.last_scan.profile_id === activeId)
        ? musicState.last_scan
        : null;
      renderMusicTracks(scan, activeProfile);
    });
  }
})();
