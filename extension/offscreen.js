let otpSse = null;
let deviceSse = null;
let currentUuid = null;
let currentIdToken = '';
let heartbeatInterval = null;
let tokenRefreshInterval = null;
let otpReconnectTimer = null;
let deviceReconnectTimer = null;
let suppressUnloadInactive = false;
let latestDeviceState = null;
let lastOtpSseActivityMs = 0;
let lastDeviceSseActivityMs = 0;
let sseWatchdogInterval = null;
let bgPort = null;
let bgPortPingInterval = null;

function applySseMutation(baseObj, pathStr, data) {
    const cleanPath = (pathStr || '/').replace(/^\/+/, '');
    if (!cleanPath) {
        if (data === null) return null;
        if (typeof data === 'object') return { ...data };
        return baseObj;
    }
    const next = (baseObj && typeof baseObj === 'object') ? { ...baseObj } : {};
    const parts = cleanPath.split('/');
    if (parts.length === 1) {
        if (data === null) delete next[parts[0]];
        else next[parts[0]] = data;
    } else {
        let cur = next;
        for (let i = 0; i < parts.length - 1; i++) {
            const k = parts[i];
            if (!cur[k] || typeof cur[k] !== 'object') cur[k] = {};
            else cur[k] = { ...cur[k] };
            cur = cur[k];
        }
        const leaf = parts[parts.length - 1];
        if (data === null) delete cur[leaf];
        else cur[leaf] = data;
    }
    return next;
}

let lastPulseOkMs = 0;
let pulseInFlight = false;
let pulseFailLogged = false;

function logOffscreen(tag, msg) {
    try {
        chrome.runtime.sendMessage({ target: 'background', action: 'append_debug_log', tag, msg }).catch(() => {});
    } catch (_) {}
}

let pulseFn = null;
let setupOtpFn = null;
let setupDeviceFn = null;

function startHeartbeatLoop(uuid) {
    if (!uuid) return;
    currentUuid = uuid;
    suppressUnloadInactive = false;
    if (heartbeatInterval) clearInterval(heartbeatInterval);

    const pulse = async (markActive = false) => {
        if (currentUuid !== uuid || pulseInFlight) return;
        pulseInFlight = true;
        try {
            const session = await OtpSyncAuth.getFirebaseAuthSession().catch(() => null);
            if (!session || !session.idToken) {
                if (!pulseFailLogged) {
                    pulseFailLogged = true;
                    logOffscreen('HEARTBEAT', 'No auth session in offscreen yet; waiting for background');
                }
                return;
            }
            currentIdToken = session.idToken;
            const bodyObj = {
                lastSeen: { ".sv": "timestamp" },
                status: "active"
            };
            if (markActive) {
                bodyObj.lastActive = { ".sv": "timestamp" };
            }
            const res = await OtpSyncAuth.authFetch(`https://otpsync-adf52-default-rtdb.asia-southeast1.firebasedatabase.app/devices/${uuid}.json`, {
                method: 'PATCH',
                timeoutMs: 6000,
                headers: { 'Content-Type': 'application/json' },
                body: JSON.stringify(bodyObj)
            });
            if (res && res.ok) {
                const wasFirst = lastPulseOkMs === 0;
                lastPulseOkMs = Date.now();
                pulseFailLogged = false;
                if (wasFirst || markActive) {
                    logOffscreen('HEARTBEAT', `Pulse OK (HTTP ${res.status})`);
                }
            } else {
                const code = res ? res.status : 'no-res';
                if (!pulseFailLogged) {
                    pulseFailLogged = true;
                    logOffscreen('HEARTBEAT', `Pulse failed HTTP ${code}`);
                }
            }
        } catch (err) {
            if (!pulseFailLogged) {
                pulseFailLogged = true;
                logOffscreen('HEARTBEAT', `Pulse error: ${err && err.message ? err.message : 'unknown'}`);
            }
        } finally {
            pulseInFlight = false;
        }
    };

    pulseFn = pulse;
    pulse(true); // Immediate initial pulse with lastActive
    heartbeatInterval = setInterval(() => pulse(false), 2500); // Fast 2.5s server-timestamped heartbeat with 8s Android TTL
}

// Persistent keepalive port + 20s ping keeps background SW warm so OTP events fire with 0ms cold-start delay
function connectBgPort() {
    try {
        if (bgPortPingInterval) {
            clearInterval(bgPortPingInterval);
            bgPortPingInterval = null;
        }
        bgPort = chrome.runtime.connect({ name: 'offscreen-sse' });
        bgPortPingInterval = setInterval(() => {
            try {
                if (bgPort) bgPort.postMessage({ type: 'keepalive-ping' });
            } catch (_) {}
        }, 20000);
        bgPort.onDisconnect.addListener(() => {
            bgPort = null;
            if (bgPortPingInterval) {
                clearInterval(bgPortPingInterval);
                bgPortPingInterval = null;
            }
            setTimeout(connectBgPort, 1000);
        });
    } catch (_) {}
}
connectBgPort();

// Notify Firebase cleanly via fetch keepalive PATCH (unlike sendBeacon which forces POST and corrupts keys!)
function notifyUnloadInactive() {
    if (currentUuid && !suppressUnloadInactive && currentIdToken) {
        try {
            const url = OtpSyncAuth.buildAuthedUrl(
                `https://otpsync-adf52-default-rtdb.asia-southeast1.firebasedatabase.app/devices/${currentUuid}.json`,
                currentIdToken
            );
            fetch(url, {
                method: 'PATCH',
                keepalive: true,
                headers: { 'Content-Type': 'application/json' },
                body: JSON.stringify({ status: "inactive" })
            }).catch(() => {});
        } catch (_) {}
    }
}

window.addEventListener('beforeunload', notifyUnloadInactive);
window.addEventListener('pagehide', notifyUnloadInactive);

chrome.runtime.onMessage.addListener((message, sender, sendResponse) => {
    if (!sender || sender.id !== chrome.runtime.id || sender.tab || !message || message.target !== 'offscreen') {
        return false;
    }

    if (message.type === 'suppress-unload-inactive') {
        suppressUnloadInactive = true;
        sendResponse({ ok: true });
        return true;
    }

    if (message.type === 'ping-sse') {
        const now = Date.now();
        const otpAlive = Boolean(otpSse && otpSse.readyState === EventSource.OPEN);
        const deviceAlive = Boolean(deviceSse && deviceSse.readyState === EventSource.OPEN);
        const otpFresh = lastOtpSseActivityMs > 0 && (now - lastOtpSseActivityMs) < 48000;
        const deviceFresh = lastDeviceSseActivityMs > 0 && (now - lastDeviceSseActivityMs) < 48000;
        const pulseFresh = lastPulseOkMs > 0 && (now - lastPulseOkMs) < 15000;
        sendResponse({
            alive: otpAlive && deviceAlive && otpFresh && deviceFresh,
            otpAlive,
            deviceAlive,
            pulseFresh
        });
        return true;
    }

    if (message.type === 'start-sse') {
        const result = startSseStreams(message.uuid, message.authSession || null, Boolean(message.forceReconnect));
        sendResponse(result);
        return true;
    }

    if (message.type === 'play-ting') {
        playIphoneTing();
        sendResponse({ success: true });
        return true;
    }

    if (message.type === 'copy-data-to-clipboard') {
        const textToCopy = message.data;
        
        // Play iPhone "ting" glass chime for genuine OTP codes (not clipboard clear spaces)
        if (textToCopy && textToCopy.trim().length > 0) {
            playIphoneTing();
        }

        // Modern approach first (supported in offscreen in MV3)
        if (navigator.clipboard && navigator.clipboard.writeText) {
            navigator.clipboard.writeText(textToCopy)
                .then(() => {
                    chrome.runtime.sendMessage({ target: 'background', type: 'copy-complete' }).catch(() => {});
                    sendResponse({ success: true });
                })
                .catch(() => {
                    // Fallback to execCommand if modern fails
                    const textEl = document.getElementById('copy-area');
                    textEl.value = textToCopy;
                    textEl.focus();
                    textEl.select();
                    textEl.setSelectionRange(0, 99999);
                    document.execCommand('copy');
                    chrome.runtime.sendMessage({ target: 'background', type: 'copy-complete' }).catch(() => {});
                    sendResponse({ success: true });
                });
            return true; // async response
        } else {
            const textEl = document.getElementById('copy-area');
            textEl.value = textToCopy;
            textEl.focus();
            textEl.select();
            textEl.setSelectionRange(0, 99999);
            document.execCommand('copy');

            chrome.runtime.sendMessage({ target: 'background', type: 'copy-complete' }).catch(() => {});
            sendResponse({ success: true });
            return true;
        }
    }
});

// ─── Authentic Apple iPhone "Ting" Crystal Glass Chime ───────────────────────
let lastSoundPlayTime = 0;

function playIphoneTing() {
    const now = Date.now();
    // Strict debounce: never play twice within 1.5 seconds
    if (now - lastSoundPlayTime < 1500) return;
    lastSoundPlayTime = now;

    try {
        const audioEl = document.getElementById('ting-audio');
        if (audioEl) {
            audioEl.currentTime = 0;
            audioEl.volume = 0.95;
            const playPromise = audioEl.play();
            if (playPromise !== undefined) {
                playPromise.catch(() => {
                    const fallbackAudio = new Audio(chrome.runtime.getURL('ting_sound.mp3'));
                    fallbackAudio.volume = 0.95;
                    fallbackAudio.play().catch(() => {});
                });
            }
        } else {
            const audio = new Audio(chrome.runtime.getURL('ting_sound.mp3'));
            audio.volume = 0.95;
            audio.play().catch(() => {});
        }
    } catch (_) {}
}

function notifyBg(action, extra = {}) {
    chrome.runtime.sendMessage({ target: 'background', action, ...extra }).catch(() => {});
}

window.addEventListener('online', () => {
    if (pulseFn) pulseFn(true);
    if (setupOtpFn) setupOtpFn(false);
    if (setupDeviceFn) setupDeviceFn(false);
    notifyBg('online_check');
});
window.addEventListener('offline', () => {
    logOffscreen('NET', 'Browser offline detected');
    notifyBg('offline_detected');
});

function startSseStreams(uuid, authSession = null, forceReconnect = false) {
    if (!uuid || !/^[a-zA-Z0-9_-]{10,64}$/.test(uuid)) {
        return { success: false };
    }
    if (authSession && authSession.idToken) {
        OtpSyncAuth.setMemorySession(authSession);
        currentIdToken = authSession.idToken;
    }

    // Reuse existing healthy SSE connections for same UUID to avoid dropping events on SW wakeup
    const now = Date.now();
    const otpHealthy = otpSse && otpSse.readyState === EventSource.OPEN &&
        (lastOtpSseActivityMs === 0 || (now - lastOtpSseActivityMs) < 45000);
    const deviceHealthy = deviceSse && deviceSse.readyState === EventSource.OPEN &&
        (lastDeviceSseActivityMs === 0 || (now - lastDeviceSseActivityMs) < 45000);
    const alreadyHealthy = currentUuid === uuid && otpHealthy && deviceHealthy;
    if (alreadyHealthy && !forceReconnect) {
        if (latestDeviceState) {
            notifyBg('sse_device', { statusData: latestDeviceState });
        }
        return { success: true, reused: true };
    }

    currentUuid = uuid;
    latestDeviceState = null;
    lastPulseOkMs = 0;
    pulseFailLogged = false;
    if (otpReconnectTimer) { clearTimeout(otpReconnectTimer); otpReconnectTimer = null; }
    if (deviceReconnectTimer) { clearTimeout(deviceReconnectTimer); deviceReconnectTimer = null; }

    const otpBaseUrl = `https://otpsync-adf52-default-rtdb.asia-southeast1.firebasedatabase.app/otps/${uuid}.json`;
    const deviceBaseUrl = `https://otpsync-adf52-default-rtdb.asia-southeast1.firebasedatabase.app/devices/${uuid}.json`;

    async function setupOtp(forceAuthRefresh = false) {
        if (currentUuid !== uuid) return;
        if (otpReconnectTimer) { clearTimeout(otpReconnectTimer); otpReconnectTimer = null; }
        if (otpSse) {
            try { otpSse.close(); } catch(_) {}
            otpSse = null;
        }
        const session = await OtpSyncAuth.getFirebaseAuthSession(forceAuthRefresh).catch(() => null);
        if (!session || !session.idToken || currentUuid !== uuid) {
            if (!otpReconnectTimer && currentUuid === uuid) {
                otpReconnectTimer = setTimeout(() => setupOtp(false), 2000);
            }
            return;
        }
        currentIdToken = session.idToken;
        otpSse = new EventSource(OtpSyncAuth.buildAuthedUrl(otpBaseUrl, session.idToken));
        lastOtpSseActivityMs = Date.now();
        const touchOtpSse = () => { lastOtpSseActivityMs = Date.now(); };
        otpSse.onopen = () => {
            touchOtpSse();
            logOffscreen('SSE-OTP', 'Stream connected');
        };
        otpSse.addEventListener('keep-alive', touchOtpSse);
        otpSse.addEventListener('put', (e) => {
            touchOtpSse();
            try {
                const parsed = JSON.parse(e.data);
                if (parsed && parsed.data && parsed.data.iv && parsed.data.data) {
                    logOffscreen('SSE-OTP', 'Encrypted OTP event received');
                    notifyBg('sse_otp', { otpPayload: parsed.data });
                }
            } catch (_) {}
        });
        otpSse.addEventListener('patch', (e) => {
            touchOtpSse();
            try {
                const parsed = JSON.parse(e.data);
                if (parsed && parsed.data && (parsed.data.iv || parsed.data.data)) {
                    logOffscreen('SSE-OTP', 'Encrypted OTP patch received');
                    notifyBg('sse_otp', { otpPayload: parsed.data });
                }
            } catch (_) {}
        });
        otpSse.addEventListener('auth_revoked', () => {
            logOffscreen('SSE-OTP', 'Auth revoked, refreshing token');
            try { otpSse.close(); } catch (_) {}
            otpSse = null;
            if (!otpReconnectTimer) otpReconnectTimer = setTimeout(() => setupOtp(true), 400);
        });
        otpSse.onerror = () => {
            if (otpSse && otpSse.readyState === EventSource.CLOSED) {
                logOffscreen('SSE-OTP', 'Stream closed, reconnecting');
                try { otpSse.close(); } catch(_) {}
                otpSse = null;
                if (!otpReconnectTimer) {
                    otpReconnectTimer = setTimeout(() => setupOtp(false), 1500);
                }
            }
        };
    }

    async function setupDevice(forceAuthRefresh = false) {
        if (currentUuid !== uuid) return;
        if (deviceReconnectTimer) { clearTimeout(deviceReconnectTimer); deviceReconnectTimer = null; }
        if (deviceSse) {
            try { deviceSse.close(); } catch(_) {}
            deviceSse = null;
        }
        const session = await OtpSyncAuth.getFirebaseAuthSession(forceAuthRefresh).catch(() => null);
        if (!session || !session.idToken || currentUuid !== uuid) {
            if (!deviceReconnectTimer && currentUuid === uuid) {
                deviceReconnectTimer = setTimeout(() => setupDevice(false), 2000);
            }
            return;
        }
        currentIdToken = session.idToken;
        deviceSse = new EventSource(OtpSyncAuth.buildAuthedUrl(deviceBaseUrl, session.idToken));
        lastDeviceSseActivityMs = Date.now();
        const touchDeviceSse = () => { lastDeviceSseActivityMs = Date.now(); };
        deviceSse.onopen = () => {
            touchDeviceSse();
            logOffscreen('SSE-DEV', 'Device stream connected');
        };
        deviceSse.addEventListener('keep-alive', touchDeviceSse);

        const handleDeviceSseEvent = (eventType, rawData, isInitialPut = false) => {
            touchDeviceSse();
            if (!rawData) return;
            let shouldNotifyBg = isInitialPut;
            try {
                const parsed = JSON.parse(rawData);
                const path = parsed && parsed.path ? parsed.path : '/';
                const payload = parsed ? parsed.data : undefined;

                if (!isInitialPut && ((path === '/livePeep' && payload != null) ||
                    (path === '/' && payload && typeof payload === 'object' && payload.livePeep) ||
                    (parsed && parsed.livePeep))) {
                    logOffscreen('SSE-DEV', 'livePeep ping -> sending livePong');
                    OtpSyncAuth.authFetch(deviceBaseUrl, {
                        method: 'PATCH',
                        timeoutMs: 4000,
                        headers: { 'Content-Type': 'application/json' },
                        body: JSON.stringify({
                            livePong: { ".sv": "timestamp" },
                            lastSeen: { ".sv": "timestamp" },
                            status: "active"
                        })
                    }).catch(() => {});
                }

                const prevState = latestDeviceState ? { ...latestDeviceState } : null;
                if (eventType === 'put') {
                    latestDeviceState = applySseMutation(latestDeviceState, path, payload);
                } else if (eventType === 'patch' && payload && typeof payload === 'object') {
                    if (path === '/') {
                        latestDeviceState = { ...(latestDeviceState || {}), ...payload };
                    } else {
                        latestDeviceState = applySseMutation(latestDeviceState, path, payload);
                    }
                }

                const importantKeys = ['syncEnabled', 'status', 'language', 'accountName', 'app_error', 'dateLinked'];
                const importantChanged = !prevState || !latestDeviceState ||
                    importantKeys.some(k => prevState[k] !== latestDeviceState[k]);

                if ((payload === null && path === '/') || importantChanged) {
                    shouldNotifyBg = true;
                } else if (path === '/syncEnabled' || path === '/language' || path === '/accountName' || path === '/app_error' || path === '/dateLinked') {
                    shouldNotifyBg = true;
                } else if (path === '/status') {
                    shouldNotifyBg = !prevState || prevState.status !== latestDeviceState.status;
                }
            } catch (_) {}

            if (shouldNotifyBg) {
                notifyBg('sse_device', { statusData: latestDeviceState });
            }
        };

        let deviceSseReady = false;
        deviceSse.addEventListener('put', (e) => {
            const isFirst = !deviceSseReady;
            deviceSseReady = true;
            handleDeviceSseEvent('put', e.data, isFirst);
        });
        deviceSse.addEventListener('patch', (e) => {
            handleDeviceSseEvent('patch', e.data, false);
        });
        deviceSse.addEventListener('auth_revoked', () => {
            logOffscreen('SSE-DEV', 'Auth revoked, refreshing token');
            try { deviceSse.close(); } catch (_) {}
            deviceSse = null;
            if (!deviceReconnectTimer) deviceReconnectTimer = setTimeout(() => setupDevice(true), 400);
        });
        deviceSse.onerror = () => {
            if (deviceSse && deviceSse.readyState === EventSource.CLOSED) {
                logOffscreen('SSE-DEV', 'Stream closed, reconnecting');
                try { deviceSse.close(); } catch(_) {}
                deviceSse = null;
                if (!deviceReconnectTimer) {
                    deviceReconnectTimer = setTimeout(() => setupDevice(false), 1500);
                }
            }
        };
    }

    setupOtpFn = setupOtp;
    setupDeviceFn = setupDevice;
    setupOtp(false);
    setupDevice(false);
    startHeartbeatLoop(uuid);
    if (sseWatchdogInterval) clearInterval(sseWatchdogInterval);
    sseWatchdogInterval = setInterval(() => {
        if (currentUuid !== uuid) return;
        const nowMs = Date.now();
        if (!otpSse || otpSse.readyState === EventSource.CLOSED ||
            (lastOtpSseActivityMs > 0 && (nowMs - lastOtpSseActivityMs) > 45000)) {
            setupOtp(false);
        }
        if (!deviceSse || deviceSse.readyState === EventSource.CLOSED ||
            (lastDeviceSseActivityMs > 0 && (nowMs - lastDeviceSseActivityMs) > 45000)) {
            setupDevice(false);
        }
    }, 20000);
    if (tokenRefreshInterval) clearInterval(tokenRefreshInterval);
    tokenRefreshInterval = setInterval(async () => {
        if (currentUuid !== uuid) return;
        const session = await OtpSyncAuth.getFirebaseAuthSession(true).catch(() => null);
        if (session && session.idToken) {
            currentIdToken = session.idToken;
            setupOtp(false);
            setupDevice(false);
        }
    }, 45 * 60 * 1000);

    return { success: true };
}

// Self-recover on boot even if background SW's initial start-sse raced offscreen script load
setTimeout(async () => {
    if (currentUuid) return;
    try {
        const cfg = await chrome.runtime.sendMessage({ target: 'background', action: 'get_sse_config' });
        if (cfg && cfg.linked && !cfg.terminated && cfg.uuid) {
            logOffscreen('BOOT', 'Offscreen self-started SSE via config pull');
            startSseStreams(cfg.uuid, cfg.session || null, false);
        }
    } catch (_) {}
}, 150);
