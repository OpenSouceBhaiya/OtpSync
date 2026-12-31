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

function applySseMutation(baseObj, pathStr, data, mergeLeafObject = false) {
    const cleanPath = (pathStr || '/').replace(/^\/+/, '');
    if (!cleanPath) {
        if (data === null) return null;
        if (typeof data === 'object') return mergeLeafObject ? { ...(baseObj || {}), ...data } : { ...data };
        return baseObj;
    }
    const next = (baseObj && typeof baseObj === 'object') ? { ...baseObj } : {};
    const parts = cleanPath.split('/');
    const UNSAFE_KEYS = new Set(['__proto__', 'constructor', 'prototype']);
    if (parts.some(p => UNSAFE_KEYS.has(p))) return next;
    if (parts.length === 1) {
        if (data === null) delete next[parts[0]];
        else if (mergeLeafObject && data && typeof data === 'object' && !Array.isArray(data) && next[parts[0]] && typeof next[parts[0]] === 'object') {
            next[parts[0]] = { ...next[parts[0]], ...data };
        } else next[parts[0]] = data;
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
        else if (mergeLeafObject && data && typeof data === 'object' && !Array.isArray(data) && cur[leaf] && typeof cur[leaf] === 'object') {
            cur[leaf] = { ...cur[leaf], ...data };
        } else cur[leaf] = data;
    }
    return next;
}

let lastPulseOkMs = 0;
let pulseInFlight = false;
let consecutivePulseFailures = 0;
let otpSetupSeq = 0;
let deviceSetupSeq = 0;

let pulseFn = null;
let setupOtpFn = null;
let setupDeviceFn = null;

function startHeartbeatLoop(uuid) {
    if (!uuid) return;
    currentUuid = uuid;
    suppressUnloadInactive = false;
    consecutivePulseFailures = 0;
    if (heartbeatInterval) clearInterval(heartbeatInterval);

    const pulse = async (markActive = false) => {
        if (currentUuid !== uuid || pulseInFlight) return;
        pulseInFlight = true;
        try {
            const session = await OtpSyncAuth.getFirebaseAuthSession().catch(() => null);
            if (!session || !session.idToken) {
                consecutivePulseFailures++;
                if (consecutivePulseFailures >= 2) {
                    notifyBg('network_probe_failed');
                }
                return;
            }
            currentIdToken = session.idToken;
            if (latestDeviceState && latestDeviceState.status === 'terminated') {
                return;
            }
            const bodyObj = {
                lastSeen: { ".sv": "timestamp" }
            };
            if (!latestDeviceState || (latestDeviceState.status !== 'paused' && latestDeviceState.status !== 'error_no_accounts')) {
                bodyObj.status = "active";
            }
            if (markActive) {
                bodyObj.lastActive = { ".sv": "timestamp" };
            }
            const res = await OtpSyncAuth.authFetch(`https://otpsync-adf52-default-rtdb.asia-southeast1.firebasedatabase.app/devices/${uuid}.json`, {
                method: 'PATCH',
                timeoutMs: 3500,
                headers: { 'Content-Type': 'application/json' },
                body: JSON.stringify(bodyObj)
            });
            if (res && res.ok) {
                const wasDegraded = consecutivePulseFailures >= 2 || lastPulseOkMs === 0;
                consecutivePulseFailures = 0;
                lastPulseOkMs = Date.now();
                if (wasDegraded) {
                    notifyBg('network_probe_ok');
                }
            } else {
                consecutivePulseFailures++;
                if (consecutivePulseFailures >= 2) {
                    notifyBg('network_probe_failed');
                }
            }
        } catch (_) {
            consecutivePulseFailures++;
            if (consecutivePulseFailures >= 2) {
                notifyBg('network_probe_failed');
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
        const textToCopy = typeof message.data === 'string' ? message.data : '';
        if (!textToCopy || textToCopy.trim().length === 0) {
            sendResponse({ success: false });
            return true;
        }
        if (message.playChime !== false) {
            playIphoneTing();
        }
        // Unfocused MV3 offscreen documents copy instantaneously via hidden textarea + execCommand without NotAllowedError retry latency
        try {
            const textEl = document.getElementById('copy-area');
            if (textEl) {
                textEl.value = textToCopy;
                textEl.focus();
                textEl.select();
                textEl.setSelectionRange(0, textToCopy.length);
                if (document.execCommand('copy')) {
                    sendResponse({ success: true });
                    return true;
                }
            }
        } catch (_) {}
        if (navigator.clipboard && navigator.clipboard.writeText) {
            navigator.clipboard.writeText(textToCopy)
                .then(() => sendResponse({ success: true }))
                .catch(() => sendResponse({ success: false }));
            return true;
        }
        sendResponse({ success: false });
        return true;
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
    const otpHealthy = otpSse && (otpSse.readyState === EventSource.OPEN || otpSse.readyState === EventSource.CONNECTING) &&
        (lastOtpSseActivityMs === 0 || (now - lastOtpSseActivityMs) < 45000);
    const deviceHealthy = deviceSse && (deviceSse.readyState === EventSource.OPEN || deviceSse.readyState === EventSource.CONNECTING) &&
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
    if (otpReconnectTimer) { clearTimeout(otpReconnectTimer); otpReconnectTimer = null; }
    if (deviceReconnectTimer) { clearTimeout(deviceReconnectTimer); deviceReconnectTimer = null; }

    const otpBaseUrl = `https://otpsync-adf52-default-rtdb.asia-southeast1.firebasedatabase.app/otps/${uuid}.json`;
    const deviceBaseUrl = `https://otpsync-adf52-default-rtdb.asia-southeast1.firebasedatabase.app/devices/${uuid}.json`;

    async function setupOtp(forceAuthRefresh = false) {
        if (currentUuid !== uuid) return;
        const mySeq = ++otpSetupSeq;
        if (otpReconnectTimer) { clearTimeout(otpReconnectTimer); otpReconnectTimer = null; }
        if (otpSse) {
            try { otpSse.close(); } catch(_) {}
            otpSse = null;
        }
        const session = await OtpSyncAuth.getFirebaseAuthSession(forceAuthRefresh).catch(() => null);
        if (mySeq !== otpSetupSeq || currentUuid !== uuid) return;
        if (!session || !session.idToken) {
            if (!otpReconnectTimer && currentUuid === uuid) {
                otpReconnectTimer = setTimeout(() => setupOtp(false), 2000);
            }
            return;
        }
        currentIdToken = session.idToken;
        otpSse = new EventSource(OtpSyncAuth.buildAuthedUrl(otpBaseUrl, session.idToken));
        lastOtpSseActivityMs = Date.now();
        const touchOtpSse = () => { lastOtpSseActivityMs = Date.now(); };
        let otpConsecErrors = 0;
        otpSse.onopen = () => {
            otpConsecErrors = 0;
            touchOtpSse();
        };
        otpSse.addEventListener('keep-alive', touchOtpSse);
        otpSse.addEventListener('put', (e) => {
            touchOtpSse();
            try {
                const parsed = JSON.parse(e.data);
                if (parsed && parsed.data && parsed.data.iv && parsed.data.data) {
                    notifyBg('sse_otp', { otpPayload: parsed.data });
                }
            } catch (_) {}
        });
        otpSse.addEventListener('patch', (e) => {
            touchOtpSse();
            try {
                const parsed = JSON.parse(e.data);
                if (parsed && parsed.data && parsed.data.iv && parsed.data.data) {
                    notifyBg('sse_otp', { otpPayload: parsed.data });
                }
            } catch (_) {}
        });
        otpSse.addEventListener('auth_revoked', () => {
            try { otpSse.close(); } catch (_) {}
            otpSse = null;
            if (!otpReconnectTimer) otpReconnectTimer = setTimeout(() => setupOtp(true), 400);
        });
        otpSse.onerror = () => {
            if (otpSse && otpSse.readyState === EventSource.CLOSED) {
                otpConsecErrors++;
                try { otpSse.close(); } catch(_) {}
                otpSse = null;
                if (!otpReconnectTimer) {
                    otpReconnectTimer = setTimeout(() => setupOtp(otpConsecErrors >= 2), 1500);
                }
            }
        };
    }

    async function setupDevice(forceAuthRefresh = false) {
        if (currentUuid !== uuid) return;
        const mySeq = ++deviceSetupSeq;
        if (deviceReconnectTimer) { clearTimeout(deviceReconnectTimer); deviceReconnectTimer = null; }
        if (deviceSse) {
            try { deviceSse.close(); } catch(_) {}
            deviceSse = null;
        }
        const session = await OtpSyncAuth.getFirebaseAuthSession(forceAuthRefresh).catch(() => null);
        if (mySeq !== deviceSetupSeq || currentUuid !== uuid) return;
        if (!session || !session.idToken) {
            if (!deviceReconnectTimer && currentUuid === uuid) {
                deviceReconnectTimer = setTimeout(() => setupDevice(false), 2000);
            }
            return;
        }
        currentIdToken = session.idToken;
        deviceSse = new EventSource(OtpSyncAuth.buildAuthedUrl(deviceBaseUrl, session.idToken));
        lastDeviceSseActivityMs = Date.now();
        const touchDeviceSse = () => { lastDeviceSseActivityMs = Date.now(); };
        let deviceConsecErrors = 0;
        deviceSse.onopen = () => {
            deviceConsecErrors = 0;
            touchDeviceSse();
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
                    if (!latestDeviceState || latestDeviceState.status !== 'terminated') {
                        const pongBody = {
                            livePong: { ".sv": "timestamp" },
                            lastSeen: { ".sv": "timestamp" }
                        };
                        if (!latestDeviceState || (latestDeviceState.status !== 'paused' && latestDeviceState.status !== 'error_no_accounts')) {
                            pongBody.status = "active";
                        }
                        OtpSyncAuth.authFetch(deviceBaseUrl, {
                            method: 'PATCH',
                            timeoutMs: 4000,
                            headers: { 'Content-Type': 'application/json' },
                            body: JSON.stringify(pongBody)
                        }).catch(() => {});
                    }
                }

                const prevState = latestDeviceState ? { ...latestDeviceState } : null;
                if (eventType === 'put') {
                    latestDeviceState = applySseMutation(latestDeviceState, path, payload, false);
                } else if (eventType === 'patch' && payload && typeof payload === 'object') {
                    latestDeviceState = applySseMutation(latestDeviceState, path, payload, true);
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
            try { deviceSse.close(); } catch (_) {}
            deviceSse = null;
            if (!deviceReconnectTimer) deviceReconnectTimer = setTimeout(() => setupDevice(true), 400);
        });
        deviceSse.onerror = () => {
            if (deviceSse && deviceSse.readyState === EventSource.CLOSED) {
                deviceConsecErrors++;
                try { deviceSse.close(); } catch(_) {}
                deviceSse = null;
                if (!deviceReconnectTimer) {
                    deviceReconnectTimer = setTimeout(() => setupDevice(deviceConsecErrors >= 2), 1500);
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
        const prevToken = currentIdToken;
        const session = await OtpSyncAuth.getFirebaseAuthSession(true).catch(() => null);
        if (session && session.idToken && session.idToken !== prevToken) {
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
            startSseStreams(cfg.uuid, cfg.session || null, false);
        }
    } catch (_) {}
}, 150);
