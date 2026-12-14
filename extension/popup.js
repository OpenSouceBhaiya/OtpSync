// popup.js — OTP Sync Extension

function generateUUID() { return crypto.randomUUID(); }

function escapeHtml(str) {
    if (!str) return '';
    return String(str)
        .replace(/&/g, '&amp;')
        .replace(/</g, '&lt;')
        .replace(/>/g, '&gt;')
        .replace(/"/g, '&quot;')
        .replace(/'/g, '&#39;');
}

function generateAESKey() {
    const array = new Uint8Array(32);
    crypto.getRandomValues(array);
    let binary = '';
    for (let i = 0; i < array.byteLength; i++) binary += String.fromCharCode(array[i]);
    return btoa(binary);
}

function timeAgo(ts) {
    const diff = Math.floor((Date.now() - ts) / 1000);
    if (diff < 60) return `${diff}s ago`;
    if (diff < 3600) return `${Math.floor(diff / 60)}m ago`;
    return `${Math.floor(diff / 3600)}h ago`;
}

// ─── Wave Emoji Animation ────────────────────────────────────────────────────
// Local bundled Noto Animated Emoji: waving hand 👋 (matches wave_static.svg identically)
const WAVE_GIF_URL = 'wave_anim.gif';
// Duration of the wave GIF (Noto wave hand ≈ 2s loop, we show it for one cycle)
const WAVE_DURATION_MS = 2000;

let waveTimeout = null;

function playWave() {
    const staticEl = document.getElementById('wave-static');
    const animEl = document.getElementById('wave-animated');
    if (!staticEl || !animEl) return;

    // Reload GIF frame cleanly on replay so every click/greet waves from frame 0
    animEl.src = '';
    animEl.src = WAVE_GIF_URL;

    // Show animated, hide static
    staticEl.style.opacity = '0';
    animEl.classList.add('playing');

    // Clear any previous timer
    if (waveTimeout) clearTimeout(waveTimeout);

    // After one cycle, hide animated and show static again
    waveTimeout = setTimeout(() => {
        animEl.classList.remove('playing');
        staticEl.style.opacity = '1';
    }, WAVE_DURATION_MS);
}

// ─── Time Greeting ────────────────────────────────────────────────────────
function renderGreeting(nameOverride) {
    const timeEl = document.getElementById('greeting-time');
    const nameEl = document.getElementById('greeting-name');
    if (!timeEl) return;

    const hour = new Date().getHours();
    const timeGreet = hour < 12 ? 'Good Morning' : hour < 17 ? 'Good Afternoon' : 'Good Evening';

    function setName(name) {
        if (name) {
            timeEl.textContent = timeGreet + ",";
            nameEl.textContent = name;
            nameEl.style.display = 'block';
        } else {
            timeEl.textContent = timeGreet;
            nameEl.style.display = 'none';
        }
    }

    if (nameOverride !== undefined) {
        setName(nameOverride);
        return;
    }
    chrome.storage.local.get(['userName'], (data) => {
        if (chrome.runtime.lastError || !data) return;
        setName(data.userName || null);
    });
}

// ─── OTP History ──────────────────────────────────────────────────────────────
let otpHistoryTimerIntervals = [];

function clearOtpHistoryTimers() {
    otpHistoryTimerIntervals.forEach(id => clearInterval(id));
    otpHistoryTimerIntervals = [];
}

function formatCountdown(msRemaining) {
    if (msRemaining <= 0) return { text: 'Expired', color: '#EF4444' };
    const totalSecs = Math.floor(msRemaining / 1000);
    const mins = Math.floor(totalSecs / 60);
    const secs = totalSecs % 60;
    const text = mins > 0 ? `${mins}m ${secs}s` : `${secs}s`;
    let color = '#6B7280'; // subtle gray default
    if (msRemaining < 60_000) color = '#EF4444';      // red < 1 min
    else if (msRemaining < 3 * 60_000) color = '#FFAA00'; // orange < 3 min
    return { text, color };
}

let lastRenderedHistorySig = null;

function renderOtpHistory(force = false) {
    chrome.storage.local.get(['otpHistory'], (data) => {
        if (chrome.runtime.lastError || !data) return;
        const history = ((data && Array.isArray(data.otpHistory)) ? data.otpHistory : []).filter(item => {
            const exp = item.expiresAt || (item.time + 10 * 60 * 1000);
            return Date.now() < exp;
        });

        const sig = JSON.stringify(history.map(h => `${h.otp}|${h.time}|${Boolean(h.isDuplicate)}`));
        if (!force && sig === lastRenderedHistorySig) {
            return;
        }
        lastRenderedHistorySig = sig;
        clearOtpHistoryTimers();
        chrome.storage.local.set({ otpHistory: history });

        const container = document.getElementById('otp-history-list');
        const section = document.getElementById('otp-history-section');
        if (!container || !section) return;

        if (history.length === 0) { section.classList.add('hidden'); return; }
        section.classList.remove('hidden');
        container.innerHTML = '';

        history.forEach(item => {
            const div = document.createElement('div');
            div.className = 'otp-history-item';

            const clipboardSvg = `<svg class="otp-copy-icon" width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="#8E8A9F" stroke-width="2"><rect x="9" y="9" width="13" height="13" rx="2" ry="2"></rect><path d="M5 15H4a2 2 0 0 1-2-2V4a2 2 0 0 1 2-2h9a2 2 0 0 1 2 2v1"></path></svg>`;

            // Build timer pill element id so we can update it
            const timerId = `timer-${item.time}`;
            const expiresAt = item.expiresAt || (item.time + 10 * 60 * 1000);
            const initialCountdown = formatCountdown(expiresAt - Date.now());

            const isDup = Boolean(item.isDuplicate);
            const badgeHtml = isDup ? `<span style="font-size:10px;font-weight:600;padding:2px 7px;border-radius:6px;background:rgba(0,255,163,0.15);color:#00FFA3;border:1px solid rgba(0,255,163,0.3);letter-spacing:0.3px;white-space:nowrap;">Same OTP · Copied</span>` : '';

            div.innerHTML = `
                <div style="display:flex;justify-content:space-between;align-items:center;">
                    <div style="display:flex;align-items:center;gap:8px;">
                        <div class="otp-history-code">${escapeHtml(item.otp)}</div>
                        ${badgeHtml}
                    </div>
                    <div class="otp-copy-btn" title="Copy OTP">${clipboardSvg}</div>
                </div>
                <div class="otp-history-meta" style="display:flex;justify-content:space-between;align-items:center;">
                    <span><span class="otp-history-sender">${escapeHtml(item.sender)}</span> · <span>${timeAgo(item.time)}</span></span>
                    <span id="${timerId}" style="font-size:10px;font-weight:600;padding:1px 6px;border-radius:6px;background:${initialCountdown.color}1A;color:${initialCountdown.color};flex-shrink:0;margin-left:6px;">⏱ ${initialCountdown.text}</span>
                </div>
            `;

            div.addEventListener('click', () => {
                navigator.clipboard.writeText(item.otp).catch(() => {});
                const btn = div.querySelector('.otp-copy-btn');
                const checkSvg = `<svg class="otp-copy-icon check" width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="#00FFA3" stroke-width="2.5"><polyline points="20 6 9 17 4 12"></polyline></svg>`;
                btn.innerHTML = checkSvg;
                setTimeout(() => { btn.innerHTML = clipboardSvg; }, 2000);
            });
            container.appendChild(div);

            // Start per-item countdown interval
            const intervalId = setInterval(() => {
                const el = document.getElementById(timerId);
                if (!el) { clearInterval(intervalId); return; }
                const msLeft = expiresAt - Date.now();
                if (msLeft <= 0) {
                    clearInterval(intervalId);
                    renderOtpHistory(true);
                    return;
                }
                const fmt = formatCountdown(msLeft);
                el.textContent = `⏱ ${fmt.text}`;
                el.style.color = fmt.color;
                el.style.background = `${fmt.color}1A`;
            }, 1000);
            otpHistoryTimerIntervals.push(intervalId);
        });
    });
}

// ─── Connectivity & Shared Debug Log ─────────────────────────────────────────
function formatLogClock(ts) {
    try {
        const d = new Date(ts || Date.now());
        return d.toLocaleTimeString([], { hour12: false, hour: '2-digit', minute: '2-digit', second: '2-digit' });
    } catch (_) {
        return '--:--:--';
    }
}

function logDebug(msg, tag = 'POPUP') {
    if (!msg) return;
    chrome.runtime.sendMessage({ action: 'append_debug_log', tag, msg }).catch(() => {});
}

let cachedMergedDebugLines = [];

function updateGlobalErrors() {
    const listEl = document.getElementById('debug-log-list');
    const countEl = document.getElementById('debug-log-count');
    const liveDotEl = document.getElementById('debug-live-dot');
    if (!listEl) return;

    chrome.storage.local.get(['debugLogs', 'globalErrors'], (data) => {
        if (chrome.runtime.lastError || !data) return;
        const debugLogs = Array.isArray(data.debugLogs) ? data.debugLogs : [];
        const errors = Array.isArray(data.globalErrors) ? data.globalErrors.map(e => ({
            tag: 'ERR',
            msg: e && e.msg ? e.msg : String(e || ''),
            time: e && e.time ? e.time : 0
        })) : [];

        const merged = [...debugLogs, ...errors]
            .filter(item => item && item.msg)
            .sort((a, b) => (b.time || 0) - (a.time || 0))
            .slice(0, 80);

        cachedMergedDebugLines = merged;
        if (countEl) countEl.textContent = String(merged.length);
        if (liveDotEl) {
            const hasErr = errors.length > 0;
            liveDotEl.classList.toggle('error', hasErr);
        }

        if (merged.length === 0) {
            listEl.innerHTML = '<div class="debug-log-empty">No events captured yet.</div>';
            return;
        }

        listEl.innerHTML = '';
        merged.forEach((entry) => {
            const row = document.createElement('div');
            row.className = 'debug-log-entry';

            const timeSpan = document.createElement('span');
            timeSpan.className = 'debug-entry-time';
            timeSpan.textContent = formatLogClock(entry.time);

            const tag = String(entry.tag || 'EXT').toUpperCase();
            const tagSpan = document.createElement('span');
            tagSpan.className = 'debug-entry-tag' + (tag === 'ERR' || tag === 'UNLINK' ? ' err' : '');
            tagSpan.textContent = `[${tag}]`;

            const msgSpan = document.createElement('span');
            msgSpan.className = 'debug-entry-msg';
            msgSpan.textContent = entry.msg;

            row.appendChild(timeSpan);
            row.appendChild(tagSpan);
            row.appendChild(msgSpan);
            listEl.appendChild(row);
        });
    });
}

// ─── Device Name Detection ────────────────────────────────────────────────────
async function getDeviceName() {
    // Try high-entropy UA data first (gives model on some devices)
    if (navigator.userAgentData && navigator.userAgentData.getHighEntropyValues) {
        try {
            const ua = await navigator.userAgentData.getHighEntropyValues(['model', 'platform', 'platformVersion']);
            if (ua.model && ua.model.length > 0 && ua.model !== '') {
                return ua.model; // e.g. "HP EliteBook 840"
            }
            // Fallback to platform
            const os = ua.platform || '';
            if (os.toLowerCase().includes('windows')) return 'Windows PC';
            if (os.toLowerCase().includes('mac')) return 'Mac';
            if (os.toLowerCase().includes('chromeos')) return 'Chrome OS';
            if (os.toLowerCase().includes('linux')) return 'Linux PC';
        } catch (e) { console.warn("Failed to get high entropy user agent:", e); }
    }
    // Legacy UA string fallback
    const ua = navigator.userAgent;
    if (ua.includes('Win')) return 'Windows PC';
    if (ua.includes('Mac')) return 'Mac';
    if (ua.includes('CrOS')) return 'Chrome OS';
    if (ua.includes('Linux')) return 'Linux PC';
    return 'PC';
}

// ─── Main ─────────────────────────────────────────────────────────────────────
document.addEventListener('DOMContentLoaded', async () => {
    // Initialize connectivity state explicitly
    window.isFetchOffline = !navigator.onLine;
    window.consecutiveFetchFailures = 0;
    window.currentDeviceStatus = null;
    window.statusLoopActive = false;

    // The ONLY reliable source of truth for PC internet: browser events
    window.addEventListener('offline', () => {
        logDebug('Browser went offline → showing Connection Lost overlay');
        window.isFetchOffline = true;
        if (typeof window.updateNetworkStatus === 'function') window.updateNetworkStatus();
        chrome.runtime.sendMessage({ action: "force_icon", state: "warning" }).catch(() => {});
    });
    window.addEventListener('online', () => {
        logDebug('Browser came back online → hiding overlay');
        window.isFetchOffline = false;
        if (typeof window.updateNetworkStatus === 'function') window.updateNetworkStatus();
        chrome.runtime.sendMessage({ action: "online_check" }).catch(() => {});
    });

    // Clear stale errors (only keep last 10 minutes)
    chrome.storage.local.get(['globalErrors'], (data) => {
        if (chrome.runtime.lastError || !data) return;
        const TEN_MIN = 10 * 60 * 1000;
        const fresh = ((data && Array.isArray(data.globalErrors)) ? data.globalErrors : []).filter(e => Date.now() - e.time < TEN_MIN);
        chrome.storage.local.set({ globalErrors: fresh }, () => updateGlobalErrors());
    });

    // Initialize custom sleek language dropdown selector
    function initLanguageSelector() {
        const btnEl = document.getElementById('lang-dropdown-btn');
        const menuEl = document.getElementById('lang-menu');
        const labelEl = document.getElementById('lang-current-label');
        if (!btnEl || !menuEl || !window.I18N) return;

        function renderLanguageMenu() {
            menuEl.innerHTML = '';
            const langs = window.I18N.getAvailableLanguages();
            const current = window.I18N.getCurrentLanguage();

            langs.forEach(l => {
                const item = document.createElement('div');
                item.className = 'lang-option' + (l.code === current ? ' selected' : '');
                item.dataset.langCode = l.code;

                const nameSpan = document.createElement('span');
                nameSpan.className = 'lang-option-name';
                nameSpan.textContent = l.name || l.code;

                const nativeSpan = document.createElement('span');
                nativeSpan.className = 'lang-option-native';
                nativeSpan.textContent = l.native || l.nativeName || '';

                item.appendChild(nameSpan);
                if (l.native && l.native !== l.name) {
                    item.appendChild(nativeSpan);
                }

                if (l.code === current && labelEl) {
                    labelEl.textContent = l.name || l.code;
                }

                item.addEventListener('click', (e) => {
                    e.stopPropagation();
                    const newLang = l.code;
                    window.I18N.setAppLanguage(newLang);
                    if (labelEl) labelEl.textContent = l.name || l.code;
                    closeMenu();
                    renderLanguageMenu();

                    if (typeof renderGreeting === 'function') {
                        renderGreeting();
                    }
                    chrome.storage.local.get(['uuid'], (res) => {
                        if (res && res.uuid) {
                            OtpSyncAuth.authFetch(`https://otpsync-adf52-default-rtdb.asia-southeast1.firebasedatabase.app/devices/${res.uuid}.json`, {
                                method: 'PATCH',
                                headers: { 'Content-Type': 'application/json' },
                                body: JSON.stringify({ language: newLang })
                            }).catch(() => {});
                        }
                    });
                });

                menuEl.appendChild(item);
            });
        }

        function toggleMenu(e) {
            e.stopPropagation();
            const isClosed = menuEl.classList.contains('hidden');
            if (isClosed) {
                openMenu();
            } else {
                closeMenu();
            }
        }

        function openMenu() {
            menuEl.classList.remove('hidden');
            btnEl.classList.add('active');
            btnEl.setAttribute('aria-expanded', 'true');
        }

        function closeMenu() {
            menuEl.classList.add('hidden');
            btnEl.classList.remove('active');
            btnEl.setAttribute('aria-expanded', 'false');
        }

        btnEl.addEventListener('click', toggleMenu);

        document.addEventListener('click', (e) => {
            if (!menuEl.contains(e.target) && !btnEl.contains(e.target)) {
                closeMenu();
            }
        });

        renderLanguageMenu();

        chrome.storage.onChanged.addListener((changes, area) => {
            if (area === 'local' && changes.appLanguage && changes.appLanguage.newValue) {
                const newLang = changes.appLanguage.newValue;
                const langs = window.I18N.getAvailableLanguages();
                const matched = langs.find(l => l.code === newLang);
                if (labelEl && matched) {
                    labelEl.textContent = matched.name || matched.code;
                }
                renderLanguageMenu();
                if (window.I18N && typeof window.I18N.applyTranslations === 'function') {
                    window.I18N.applyTranslations();
                }
                if (typeof renderGreeting === 'function') {
                    renderGreeting();
                }
            }
        });
    }

    initLanguageSelector();

    // Wire up wave emoji button
    const waveBtn = document.getElementById('wave-btn');
    if (waveBtn) {
        waveBtn.addEventListener('click', playWave);
    }

    // Wire up Bottom Debug Log panel controls
    const copyDebugBtn = document.getElementById('copy-debug-log-btn');
    const clearDebugBtn = document.getElementById('clear-debug-log-btn');
    const toggleDebugBtn = document.getElementById('toggle-debug-log-btn');
    const debugLogBody = document.getElementById('debug-log-body');

    if (toggleDebugBtn && debugLogBody) {
        toggleDebugBtn.addEventListener('click', () => {
            const collapsed = debugLogBody.classList.toggle('collapsed');
            toggleDebugBtn.textContent = collapsed ? '▸' : '▾';
            toggleDebugBtn.setAttribute('aria-expanded', String(!collapsed));
        });
    }

    if (clearDebugBtn) {
        clearDebugBtn.addEventListener('click', () => {
            chrome.runtime.sendMessage({ action: 'clear_debug_logs' }).catch(() => {});
            updateGlobalErrors();
        });
    }

    if (copyDebugBtn) {
        copyDebugBtn.addEventListener('click', async () => {
            const state = await chrome.storage.local.get(['linked', 'terminated', 'uuid', 'fbAuth', 'lastKnownIconState']).catch(() => ({}));
            const ping = await chrome.runtime.sendMessage({ target: 'offscreen', type: 'ping-sse' }).catch(() => null);
            const uuidMasked = state && state.uuid ? `...${String(state.uuid).slice(-6)}` : 'none';
            const uidMasked = state && state.fbAuth && state.fbAuth.uid ? `${String(state.fbAuth.uid).slice(0, 6)}...` : 'none';
            const header = [
                '=== OTP Sync Extension Debug Log ===',
                `Time: ${new Date().toISOString()}`,
                `Linked: ${Boolean(state && state.linked)} | Terminated: ${Boolean(state && state.terminated)} | Online: ${navigator.onLine}`,
                `Icon: ${(state && state.lastKnownIconState) || 'none'} | Status: ${window.currentDeviceStatus || 'unknown'}`,
                `UUID: ${uuidMasked} | AuthUID: ${uidMasked}`,
                `Offscreen SSE: alive=${Boolean(ping && ping.alive)} otp=${Boolean(ping && ping.otpAlive)} dev=${Boolean(ping && ping.deviceAlive)} pulse=${Boolean(ping && ping.pulseFresh)}`,
                '--- Events ---'
            ];
            const lines = cachedMergedDebugLines.length > 0
                ? cachedMergedDebugLines.map(e => `${formatLogClock(e.time)} [${String(e.tag || 'EXT').toUpperCase()}] ${e.msg}`)
                : ['(no events logged)'];
            const fullText = [...header, ...lines].join('\n');

            try {
                await navigator.clipboard.writeText(fullText);
            } catch (_) {
                const ta = document.createElement('textarea');
                ta.value = fullText;
                document.body.appendChild(ta);
                ta.select();
                document.execCommand('copy');
                document.body.removeChild(ta);
            }
            const origLabel = copyDebugBtn.textContent;
            copyDebugBtn.textContent = 'Copied!';
            setTimeout(() => { copyDebugBtn.textContent = origLabel; }, 1400);
        });
    }

    chrome.storage.onChanged.addListener((changes, area) => {
        if (area === 'local' && (changes.debugLogs || changes.globalErrors)) {
            updateGlobalErrors();
        }
    });

    // Listen for real-time messages from background
    chrome.runtime.onMessage.addListener((message) => {
        if (message.action === "device_terminated") {
            showTerminatedView();
        } else if (message.action === "status_update" && message.statusData) {
            applyStatusData(message.statusData, true);
        } else if (message.action === "otp_received") {
            renderOtpHistory(true);
        } else if (message.action === "global_error_updated" || message.action === "debug_log_updated") {
            updateGlobalErrors();
        }
    });

    const reloginBtn = document.getElementById('relogin-btn');
    const unlinkBtns = [
        document.getElementById('unlink-btn'),
        document.getElementById('unlink-btn-no-account'),
        document.getElementById('unlink-btn-paused')
    ];

    // ─── Initial State Check ──────────────────────────────────────────────────
    chrome.storage.local.get(['uuid', 'aesKey', 'linked', 'qrExpiresAt', 'userName', 'terminated'], async (data) => {
        if (!data) return;
        if (data.terminated) {
            // User explicitly unlinked — show terminated view, not QR
            showTerminatedView();
        } else if (data.linked && data.uuid) {
            // Show name immediately from cache, then update when status arrives
            showLinkedState(data.userName || null);
            startStatusLoop(data.uuid);
        } else {
            startQRFlow(data);
        }
    });

    // ─── Unlink Button ────────────────────────────────────────────────────────
    unlinkBtns.forEach(btn => {
        if (btn) {
            btn.addEventListener('click', () => {
                const modal = document.getElementById('confirm-modal');
                const cancelBtn = document.getElementById('modal-cancel-btn');
                const confirmBtn = document.getElementById('modal-confirm-btn');
                if (!modal || !cancelBtn || !confirmBtn) return;
                modal.classList.remove('hidden');
                cancelBtn.onclick = () => modal.classList.add('hidden');
                confirmBtn.onclick = async () => {
                    modal.classList.add('hidden');
                    const data = await chrome.storage.local.get(['uuid']);
                    if (data.uuid) {
                        try {
                            await OtpSyncAuth.authFetch(`https://otpsync-adf52-default-rtdb.asia-southeast1.firebasedatabase.app/devices/${data.uuid}.json`, {
                                method: 'PATCH',
                                headers: { 'Content-Type': 'application/json' },
                                body: JSON.stringify({ status: "terminated", syncEnabled: false })
                            });
                        } catch (e) { console.warn("Failed to notify Firebase of termination:", e); }
                    }
                    const { appLanguage, fbAuth } = await chrome.storage.local.get(['appLanguage', 'fbAuth']);
                    await chrome.storage.local.clear();
                    // Mark as terminated so next popup open shows Session Ended, not QR
                    await chrome.storage.local.set({
                        terminated: true,
                        ...(appLanguage ? { appLanguage } : {}),
                        ...(fbAuth ? { fbAuth } : {})
                    });
                    try {
                        chrome.runtime.sendMessage({ action: "stop_listening" }).catch(() => {});
                    } catch(e) { console.warn("Failed to send stop_listening message:", e); }
                    window.location.reload();
                };
            });
        }
    });

    // ─── Re-login Button ──────────────────────────────────────────────────────
    if (reloginBtn) {
        reloginBtn.addEventListener('click', async () => {
            chrome.runtime.sendMessage({ action: "stop_listening" }).catch(() => {});
            const { appLanguage, fbAuth } = await chrome.storage.local.get(['appLanguage', 'fbAuth']);
            await chrome.storage.local.clear();
            await chrome.storage.local.set({
                ...(appLanguage ? { appLanguage } : {}),
                ...(fbAuth ? { fbAuth } : {})
            });
            window.location.reload();
        });
    }

    // ─── Status Loop ──────────────────────────────────────────────────────────
    function startStatusLoop(uuid) {
        window.statusLoopActive = true;
        checkDeviceStatus(uuid);
    }

    function stopStatusLoop() {
        window.statusLoopActive = false;
    }

    async function checkDeviceStatus(uuid) {
        if (!window.statusLoopActive) return; // stopped
        try {
            const res = await OtpSyncAuth.authFetch(`https://otpsync-adf52-default-rtdb.asia-southeast1.firebasedatabase.app/devices/${uuid}.json`, { cache: 'no-store', timeoutMs: 5000 });
            if (res.status === 401 || res.status === 403) {
                stopStatusLoop();
                const { appLanguage, fbAuth } = await chrome.storage.local.get(['appLanguage', 'fbAuth']).catch(() => ({}));
                await chrome.storage.local.clear().catch(() => {});
                await chrome.storage.local.set({
                    terminated: true,
                    linked: false,
                    ...(appLanguage ? { appLanguage } : {}),
                    ...(fbAuth ? { fbAuth } : {})
                }).catch(() => {});
                showTerminatedView();
                return;
            }
            if (!res.ok) throw new Error(`HTTP ${res.status}`);
            const data = await res.json();
            if (!data || !data.dateLinked || data.status === 'terminated') {
                stopStatusLoop();
                const { appLanguage, fbAuth } = await chrome.storage.local.get(['appLanguage', 'fbAuth']).catch(() => ({}));
                await chrome.storage.local.clear().catch(() => {});
                await chrome.storage.local.set({
                    terminated: true,
                    linked: false,
                    ...(appLanguage ? { appLanguage } : {}),
                    ...(fbAuth ? { fbAuth } : {})
                }).catch(() => {});
                showTerminatedView();
                return;
            }
            window.consecutiveFetchFailures = 0;
            if (window.isFetchOffline && navigator.onLine) {
                window.isFetchOffline = false;
                if (typeof window.updateNetworkStatus === 'function') window.updateNetworkStatus();
            }
            applyStatusData(data);
        } catch (e) {
            window.consecutiveFetchFailures++;
            if (window.consecutiveFetchFailures >= 3) {
                window.isFetchOffline = true;
                if (typeof window.updateNetworkStatus === 'function') window.updateNetworkStatus();
            }
            // Suppress the console warning to keep the console clean as requested by the user
        }
        if (window.statusLoopActive) {
            setTimeout(() => checkDeviceStatus(uuid), 2000);
        }
    }

    let lastAppliedStatusSig = null;

    function switchToView(viewId) {
        const target = document.getElementById(viewId);
        if (!target) return;
        if (!target.classList.contains('hidden')) return;
        hideAll();
        target.classList.remove('hidden');
    }

    async function applyStatusData(data, fromBackground = false) {
        if (data.accountName && data.accountName.trim() !== '') {
            await chrome.storage.local.set({ userName: data.accountName.trim() });
        }

        // Only push from popup -> background when triggered by popup's own poll (never echo back a background status_update!)
        if (!fromBackground) {
            chrome.runtime.sendMessage({ action: "sync_status_from_popup", statusData: data }).catch(() => {});
        }

        const storageData = await chrome.storage.local.get(['userName']);
        const nameToShow = (data.accountName && data.accountName.trim() !== '') ? data.accountName.trim() : (storageData.userName || null);

        const nextSig = `${data.status || ''}|${data.syncEnabled !== false}|${nameToShow || ''}|${data.language || ''}`;
        if (lastAppliedStatusSig === nextSig) {
            renderOtpHistory();
            if (typeof updateNetworkStatus === 'function') updateNetworkStatus();
            return;
        }
        lastAppliedStatusSig = nextSig;

        const statusIndicator = document.getElementById('statusIndicator');
        const statusText = document.getElementById('statusText');
        const pausedSubtitle = document.getElementById('paused-subtitle');
        const logoContainer = document.querySelector('.logo-container');

        window.currentDeviceStatus = data.status;
        
        if (logoContainer) {
            logoContainer.classList.remove('status-warning', 'status-error', 'status-active');
        }

        // Sync language from phone only when phone's metadata language actually changes
        if (data && data.language && window.I18N && window.lastSyncedPhoneLang !== data.language) {
            window.lastSyncedPhoneLang = data.language;
            if (window.I18N.getCurrentLanguage() !== data.language) {
                window.I18N.setAppLanguage(data.language);
                const labelEl = document.getElementById('lang-current-label');
                const langs = window.I18N.getAvailableLanguages();
                const matched = langs.find(l => l.code === data.language);
                if (labelEl && matched) labelEl.textContent = matched.name || matched.code;
            }
        }

        // If status is terminated, go direct to terminated view
        if (data.status === 'terminated') {
            showTerminatedView();
            return;
        }

        if (data.status === 'error_no_accounts') {
            const linkedView = document.getElementById('linked-view');
            if (linkedView.classList.contains('hidden')) {
                showLinkedState(nameToShow);
            } else {
                renderGreeting(nameToShow);
            }
            if (statusIndicator) statusIndicator.className = 'status-dot-container failing';
            if (statusText) statusText.textContent = "No Accounts Linked";
            if (logoContainer) logoContainer.classList.add('status-error');
        } else if (data.syncEnabled === false || data.status === 'paused') {
            switchToView('paused-view');
            renderGreeting(nameToShow);
            if (pausedSubtitle) pausedSubtitle.textContent = "Sync is paused. Enable the master sync switch in the OTP Sync Android app.";
            if (statusIndicator) statusIndicator.className = 'status-dot-container warning';
            if (statusText) statusText.textContent = "Sync Paused";
            if (logoContainer) logoContainer.classList.add('status-warning');
        } else {
            const linkedView = document.getElementById('linked-view');
            if (linkedView.classList.contains('hidden')) {
                showLinkedState(nameToShow);
            } else {
                renderGreeting(nameToShow);
            }
            if (statusIndicator) statusIndicator.className = 'status-dot-container working';
            if (statusText) statusText.textContent = "System Active";
            if (logoContainer) logoContainer.classList.add('status-active');
        }

        renderOtpHistory();
        
        if (typeof updateNetworkStatus === 'function') {
            updateNetworkStatus();
        }
    }

    function showLinkedState(nameOverride) {
        switchToView('linked-view');
        renderGreeting(nameOverride);
        renderOtpHistory();
        setTimeout(playWave, 300);
    }

    function showTerminatedView() {
        stopStatusLoop();
        hideAll();
        document.getElementById('terminated-view').classList.remove('hidden');
        chrome.runtime.sendMessage({ action: "stop_listening" }).catch(() => {});
        chrome.runtime.sendMessage({ action: "force_icon", state: "error" }).catch(() => {});
    }

    function hideAll() {
        ['linked-view', 'terminated-view', 'paused-view', 'no-accounts-view', 'unlinked-view', 'update-view'].forEach(id => {
            const el = document.getElementById(id);
            if (el) el.classList.add('hidden');
        });
    }

    // ─── QR Flow ──────────────────────────────────────────────────────────────
    async function startQRFlow(data) {
        chrome.runtime.sendMessage({ action: "force_icon", state: "error" }).catch(() => {});
        document.getElementById('unlinked-view').classList.remove('hidden');

        let uuid = data.uuid;
        let aesKey = data.aesKey;
        let qrExpiresAt = data.qrExpiresAt;
        const now = Date.now();

        if (!uuid || !aesKey || !qrExpiresAt || now >= qrExpiresAt) {
            uuid = generateUUID();
            aesKey = generateAESKey();
            qrExpiresAt = now + (180 * 1000); // 3 minutes
            await chrome.storage.local.set({ uuid, aesKey, qrExpiresAt, linked: false });
        }

        let extUid = '';
        try {
            const authSession = await OtpSyncAuth.getFirebaseAuthSession();
            extUid = authSession ? authSession.uid : '';
        } catch (_) {}

        async function renderQR(u, k) {
            if (!extUid) {
                try {
                    const authSession = await OtpSyncAuth.getFirebaseAuthSession();
                    extUid = authSession ? authSession.uid : '';
                } catch (_) {}
            }
            // Get real device name (may include model like "HP EliteBook") or custom name
            let pcName = data.userName;
            if (!pcName) {
                pcName = await getDeviceName();
            }

            const qrData = `https://www.opensourcebhaiya.com/apps/otpsync/connect?uuid=${encodeURIComponent(u)}&name=${encodeURIComponent(pcName)}&browser=Chrome&key=${encodeURIComponent(k)}&uid=${encodeURIComponent(extUid)}`;

            const canvas = document.getElementById('qr-code');
            const tmpCanvas = document.createElement('canvas');
            new QRious({
                element: tmpCanvas,
                value: qrData,
                size: 460,
                level: 'M',
                padding: 0,
                background: '#FFFFFF',
                foreground: '#000000'
            });

            // Crop out uneven module-rounding margin from QRious so QR fills the white box evenly with a crisp 10px quiet zone
            const tCtx = tmpCanvas.getContext('2d', { willReadFrequently: true });
            const w = tmpCanvas.width;
            const h = tmpCanvas.height;
            const imgData = tCtx.getImageData(0, 0, w, h).data;
            let minX = w, minY = h, maxX = -1, maxY = -1;
            for (let y = 0; y < h; y++) {
                const rowOff = y * w * 4;
                for (let x = 0; x < w; x++) {
                    if (imgData[rowOff + x * 4] < 128) {
                        if (x < minX) minX = x;
                        if (x > maxX) maxX = x;
                        if (y < minY) minY = y;
                        if (y > maxY) maxY = y;
                    }
                }
            }

            const destSize = 432; // Renders 2x retina crisp inside 216x216 CSS box
            const quietPad = 20;  // Clean 10px visible quiet zone border on all 4 sides
            canvas.width = destSize;
            canvas.height = destSize;
            const ctx = canvas.getContext('2d');
            ctx.fillStyle = '#FFFFFF';
            ctx.fillRect(0, 0, destSize, destSize);
            ctx.imageSmoothingEnabled = false;
            if (maxX >= minX && maxY >= minY) {
                const cropW = maxX - minX + 1;
                const cropH = maxY - minY + 1;
                const targetW = destSize - quietPad * 2;
                ctx.drawImage(tmpCanvas, minX, minY, cropW, cropH, quietPad, quietPad, targetW, targetW);
            } else {
                ctx.drawImage(tmpCanvas, 0, 0, destSize, destSize);
            }
        }

        await renderQR(uuid, aesKey);

        const timerText = document.getElementById('timer-text');
        const timerContainer = document.querySelector('.qr-timer');

        function updateTimerUI() {
            let timeLeft = Math.max(0, Math.floor((qrExpiresAt - Date.now()) / 1000));
            const m = Math.floor(timeLeft / 60).toString().padStart(2, '0');
            const s = (timeLeft % 60).toString().padStart(2, '0');
            if (timerText) timerText.textContent = `${m}:${s}`;
            if (timerContainer) {
                if (timeLeft <= 30) timerContainer.classList.add('expiring');
                else timerContainer.classList.remove('expiring');
            }
            return timeLeft;
        }
        updateTimerUI();

        window.timerInterval = setInterval(async () => {
            let timeLeft = updateTimerUI();
            if (timeLeft <= 0) {
                // Prevent overwriting uuid/aesKey if phone just scanned in the final second or poll is in flight
                const currentData = await chrome.storage.local.get(['linked']);
                if (currentData.linked || isPollInFlight) {
                    if (currentData.linked) clearInterval(window.timerInterval);
                    return;
                }
                try {
                    const lastCheck = await OtpSyncAuth.authFetch(`https://otpsync-adf52-default-rtdb.asia-southeast1.firebasedatabase.app/devices/${uuid}.json`, { cache: 'no-store', timeoutMs: 3000 });
                    if (lastCheck.ok) {
                        const checked = await lastCheck.json();
                        if (checked && checked.dateLinked) {
                            clearInterval(window.timerInterval);
                            return;
                        }
                    }
                } catch (_) {}
                uuid = generateUUID();
                aesKey = generateAESKey();
                qrExpiresAt = Date.now() + (180 * 1000); // 3 minutes
                await chrome.storage.local.set({ uuid, aesKey, qrExpiresAt, linked: false });
                await renderQR(uuid, aesKey);
                clearInterval(pollInterval);
                pollForLink(uuid, aesKey);
            }
        }, 1000);

        pollForLink(uuid, aesKey);
    }

    let pollInterval;
    let isPollInFlight = false;
    function pollForLink(uuid, aesKey) {
        const firebaseUrl = `https://otpsync-adf52-default-rtdb.asia-southeast1.firebasedatabase.app/devices/${uuid}.json`;
        if (pollInterval) clearInterval(pollInterval);

        pollInterval = setInterval(async () => {
            if (isPollInFlight) return;
            isPollInFlight = true;
            try {
                const response = await OtpSyncAuth.authFetch(firebaseUrl, { cache: 'no-store' });
                if (!response.ok) return;
                const data = await response.json();

                if (data && data.dateLinked) {
                    clearInterval(pollInterval);
                    if (window.timerInterval) clearInterval(window.timerInterval);

                    await chrome.storage.local.set({ linked: true, terminated: false });
                    if (data.accountName && data.accountName.trim() !== '') {
                        await chrome.storage.local.set({ userName: data.accountName.trim() });
                    }

                    // Immediately hide QR screen — don't wait for applyStatusData network call
                    hideAll();
                    document.getElementById('linked-view').classList.remove('hidden');
                    renderGreeting(data.accountName || null);
                    setTimeout(playWave, 300);

                    chrome.runtime.sendMessage({ action: "start_listening" }).catch(() => {});
                    applyStatusData(data);
                    startStatusLoop(uuid);
                }
            } catch (e) {
                // Suppress console warning to keep console clean
            } finally {
                isPollInFlight = false;
            }
        }, 1500);
    }

    // ─── Network Status Listener ────────────────────────────────────────────────
    let overlayHideTimer = null;
    window.updateNetworkStatus = function() {
        try {
            const fsOverlay = document.getElementById('fullscreen-overlay');
            const iconContainer = document.getElementById('fs-icon-container');
            const svg = document.getElementById('fs-svg');
            const title = document.getElementById('fs-title');
            const desc = document.getElementById('fs-desc');
            const statusIndicator = document.getElementById('statusIndicator');
            const statusText = document.getElementById('statusText');
            const logoContainer = document.querySelector('.logo-container');

            // ── PC offline (browser fired 'offline' event or consecutive fetch failures): ALWAYS block screen first ──
            if (window.isFetchOffline) {
                if (overlayHideTimer) { clearTimeout(overlayHideTimer); overlayHideTimer = null; }
                logDebug('Connection Lost overlay shown → browser confirmed PC offline');
                if (fsOverlay) {
                    fsOverlay.style.opacity = '1';
                    fsOverlay.style.visibility = 'visible';
                    fsOverlay.classList.remove('hidden');
                    if (iconContainer) {
                        iconContainer.style.background = 'rgba(239, 68, 68, 0.1)';
                        iconContainer.style.borderColor = '#EF4444';
                        iconContainer.classList.add('offline-pulse');
                        iconContainer.classList.remove('connection-restored-bounce');
                    }
                    if (svg) {
                        svg.setAttribute('stroke', '#EF4444');
                        svg.innerHTML = `
                            <line x1="2" y1="2" x2="22" y2="22"></line>
                            <path d="M16.72 11.06A10.94 10.94 0 0 1 19 12.55"></path>
                            <path d="M5 12.55a10.94 10.94 0 0 1 5.17-2.39"></path>
                            <path d="M10.71 5.05A16 16 0 0 1 22.58 9"></path>
                            <path d="M1.42 9a15.91 15.91 0 0 1 4.7-2.88"></path>
                            <path d="M8.53 16.11a6 6 0 0 1 6.95 0"></path>
                            <line x1="12" y1="20" x2="12.01" y2="20"></line>
                        `;
                    }
                    if (title) { title.textContent = 'Connection Lost'; title.style.color = '#FFF'; }
                    if (desc) { desc.textContent = 'Your PC lost internet. Waiting to resume sync...'; }
                }
                if (statusIndicator) statusIndicator.className = 'status-dot-container warning';
                if (statusText) statusText.textContent = 'Connection Lost';
                if (logoContainer) {
                    logoContainer.classList.remove('status-active', 'status-error');
                    logoContainer.classList.add('status-warning');
                }
                if (document.body) document.body.classList.add('is-offline');
                return;
            }

            // ── Hide PC-offline overlay cleanly once PC internet is restored ──
            if (fsOverlay && !fsOverlay.classList.contains('hidden')) {
                if (overlayHideTimer) clearTimeout(overlayHideTimer);
                if (iconContainer) {
                    iconContainer.style.background = 'rgba(16, 185, 129, 0.1)';
                    iconContainer.style.borderColor = '#10B981';
                    iconContainer.style.boxShadow = '0 0 24px rgba(16, 185, 129, 0.3)';
                    iconContainer.classList.remove('offline-pulse');
                    void iconContainer.offsetWidth;
                    iconContainer.classList.add('connection-restored-bounce');
                }
                if (svg) {
                    svg.setAttribute('stroke', '#10B981');
                    svg.innerHTML = `
                        <path d="M5 12.55a11 11 0 0 1 14.08 0"></path>
                        <path d="M1.42 9a16 16 0 0 1 21.16 0"></path>
                        <path d="M8.53 16.11a6 6 0 0 1 6.95 0"></path>
                        <line x1="12" y1="20" x2="12.01" y2="20"></line>
                    `;
                }
                if (title) { title.textContent = 'Connection Restored'; title.style.color = '#10B981'; }
                if (desc) { desc.textContent = 'Syncing is back online.'; }
                overlayHideTimer = setTimeout(() => {
                    if (window.isFetchOffline) return;
                    fsOverlay.style.opacity = '0';
                    overlayHideTimer = setTimeout(() => {
                        if (window.isFetchOffline) return;
                        fsOverlay.style.visibility = 'hidden';
                        fsOverlay.classList.add('hidden');
                    }, 500);
                }, 1500);
            }
            if (document.body) document.body.classList.remove('is-offline');

            // ── Phone offline: update status dot only, NEVER block the whole screen ──
            if (window.currentDeviceStatus === 'offline') {
                if (statusIndicator) statusIndicator.className = 'status-dot-container warning';
                if (statusText) statusText.textContent = 'App Offline';
                if (logoContainer) {
                    logoContainer.classList.remove('status-active', 'status-error');
                    logoContainer.classList.add('status-warning');
                }
            }
        } catch (e) { console.warn('updateNetworkStatus error', e); }
    };

    // Immediately reflect PC offline status if disconnected on startup
    if (window.isFetchOffline && typeof window.updateNetworkStatus === 'function') {
        window.updateNetworkStatus();
        chrome.runtime.sendMessage({ action: "force_icon", state: "warning" }).catch(() => {});
    }
});

