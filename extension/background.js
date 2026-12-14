// background.js — OTP Sync Chrome Extension
importScripts('firebase_auth.js');

// Top-level state (initialized before listeners to avoid Temporal Dead Zone errors)
const SERVER_TS = { ".sv": "timestamp" };
let lastHeartbeatPushMs = 0;
let isListening = false;
let lastHandledOtp = null;
let lastHandledTime = 0;
let lastDeliveredOtp = null;
let lastDeliveredTime = 0;
let iconAnimInterval = null;
let iconGeneration = 0;
let cachedIconBitmap = null;
let pollTimerId = null;
let pollGeneration = 0;
let currentIconState = 'none';
let currentUuid = null;
let offscreenSetupPromise = null;
let pendingOtpRefetch = false;
let cachedCryptoKeyB64 = null;
let cachedCryptoKey = null;
const handledCipherSignatures = new Map(); // cipherSig -> timestampMs
const UUID_SAFE_REGEX = /^[a-zA-Z0-9_-]{10,64}$/;
const activeLoginFrames = new Map(); // tabId -> Set of frameIds
let debugLogBuffer = null;
let debugLogWriteChain = Promise.resolve();

function appendDebugLog(tag, msg) {
    if (!msg) return;
    const cleanTag = String(tag || 'EXT').toUpperCase().slice(0, 12);
    const cleanMsg = String(msg).replace(/\s+/g, ' ').trim().slice(0, 220);
    if (!cleanMsg) return;
    const entry = { tag: cleanTag, msg: cleanMsg, time: Date.now() };
    debugLogWriteChain = debugLogWriteChain.then(async () => {
        try {
            if (!Array.isArray(debugLogBuffer)) {
                const stored = await chrome.storage.local.get(['debugLogs']).catch(() => ({}));
                debugLogBuffer = (stored && Array.isArray(stored.debugLogs)) ? stored.debugLogs : [];
            }
            debugLogBuffer.unshift(entry);
            if (debugLogBuffer.length > 80) debugLogBuffer.length = 80;
            await chrome.storage.local.set({ debugLogs: debugLogBuffer });
            chrome.runtime.sendMessage({ action: "debug_log_updated" }).catch(() => {});
        } catch (_) {}
    }).catch(() => {});
}
self.__otpSyncAppendLog = appendDebugLog;

function deriveIconStateFromStatus(statusData) {
    if (!statusData || !statusData.dateLinked || statusData.status === 'terminated') {
        return 'error';
    }
    if (statusData.status === 'error_no_accounts') {
        return 'error';
    }
    if (statusData.syncEnabled === false || statusData.status === 'paused' || statusData.status === 'offline' || navigator.onLine === false) {
        return 'warning';
    }
    return 'active';
}

function handleDeviceTerminated(uuid) {
    isListening = false;
    pollGeneration++;
    if (pollTimerId) { clearTimeout(pollTimerId); pollTimerId = null; }
    appendDebugLog('UNLINK', 'Device terminated remotely or unlinked');
    chrome.storage.local.get(['appLanguage', 'fbAuth', 'debugLogs']).catch(() => ({})).then(async (saved) => {
        await chrome.storage.local.clear().catch(() => {});
        await chrome.storage.local.set({
            terminated: true,
            linked: false,
            lastKnownIconState: 'error',
            ...(saved && saved.appLanguage ? { appLanguage: saved.appLanguage } : {}),
            ...(saved && saved.fbAuth ? { fbAuth: saved.fbAuth } : {}),
            ...(saved && Array.isArray(saved.debugLogs) ? { debugLogs: saved.debugLogs } : {})
        }).catch(() => {});
    });
    chrome.offscreen.hasDocument().then(async has => {
        if (has) {
            await chrome.runtime.sendMessage({ target: 'offscreen', type: 'suppress-unload-inactive' }).catch(() => {});
            await chrome.offscreen.closeDocument().catch(() => {});
        }
    }).catch(() => {});
    setToolbarIcon('error', true);
    chrome.runtime.sendMessage({ action: "device_terminated" }).catch(() => {});
}

function applyDeviceStatusSnapshot(uuid, statusData, broadcastToPopup = true) {
    if (!statusData || !statusData.dateLinked || statusData.status === 'terminated') {
        handleDeviceTerminated(uuid);
        return false;
    }
    const nextIconState = deriveIconStateFromStatus(statusData);
    setToolbarIcon(nextIconState);

    chrome.storage.local.get(['lastLoggedStatus'], (data) => {
        if (chrome.runtime.lastError || !data) return;
        if (data.lastLoggedStatus !== statusData.status) {
            console.log(`[OTP Sync] Status transition: ${data.lastLoggedStatus} -> ${statusData.status} (syncEnabled=${statusData.syncEnabled})`);
            appendDebugLog('SYNC', `Status=${statusData.status || 'unknown'} sync=${statusData.syncEnabled !== false}`);
            chrome.storage.local.set({ lastLoggedStatus: statusData.status });
        }
    });

    if (statusData.accountName && statusData.accountName.trim() !== '') {
        chrome.storage.local.set({ userName: statusData.accountName.trim() });
    }
    if (broadcastToPopup) {
        chrome.runtime.sendMessage({ action: "status_update", statusData }).catch(() => {});
    }

    if (statusData.app_error) {
        reportGlobalError("Phone Error: " + statusData.app_error);
        OtpSyncAuth.authFetch(`https://otpsync-adf52-default-rtdb.asia-southeast1.firebasedatabase.app/devices/${uuid}/app_error.json`, { method: 'DELETE', timeoutMs: 5000 }).catch(() => {});
    }
    return true;
}

function refreshLinkedIconAndState() {
    chrome.storage.local.get(['linked', 'terminated', 'uuid', 'aesKey'], (data) => {
        if (!data || !data.linked || data.terminated || !data.uuid || !UUID_SAFE_REGEX.test(data.uuid)) {
            setToolbarIcon('error', true);
            return;
        }
        sendDeviceHeartbeat(data.uuid, true, true);
        OtpSyncAuth.authFetch(`https://otpsync-adf52-default-rtdb.asia-southeast1.firebasedatabase.app/devices/${data.uuid}.json`, { cache: 'no-store', timeoutMs: 5000 })
            .then(async (r) => {
                if (r.status === 401 || r.status === 403) {
                    handleDeviceTerminated(data.uuid);
                    return;
                }
                if (!r.ok) return;
                const statusData = await r.json();
                applyDeviceStatusSnapshot(data.uuid, statusData);
            })
            .catch(() => {});
        if (data.aesKey) {
            startListening(data.uuid, data.aesKey, false);
        }
    });
}

self.addEventListener('unhandledrejection', (event) => {
    if (event.reason && event.reason.message && (
        event.reason.message.includes('No SW') ||
        event.reason.message.includes('Receiving end does not exist') ||
        event.reason.message.includes('Could not establish connection') ||
        event.reason.message.includes('Extension context invalidated')
    )) {
        event.preventDefault();
    }
});

self.addEventListener('offline', () => {
    setToolbarIcon('warning');
});
self.addEventListener('online', () => {
    refreshLinkedIconAndState();
});

// Ensure toolbar icon has NO badge text (clean icon only)
try {
    chrome.action.setBadgeText({ text: '' });
} catch (_) {}

// ─── Real-time Device Heartbeat & Status Sync ────────────────────────────────
function extractHostSafe(urlStr) {
    if (!urlStr) return '';
    try {
        return new URL(urlStr).hostname.toLowerCase();
    } catch (_) {
        return '';
    }
}

function sendDeviceHeartbeat(uuid, isUserActive = false, forceImmediate = false) {
    if (!uuid) return;
    const now = Date.now();
    if (!forceImmediate && !isUserActive && now - lastHeartbeatPushMs < 2000) return;
    if (!forceImmediate && isUserActive && now - lastHeartbeatPushMs < 1500) return;
    lastHeartbeatPushMs = now;

    chrome.windows.getLastFocused({ populate: true }, (focusedWindow) => {
        const isChromeFocused = Boolean(focusedWindow && focusedWindow.focused && focusedWindow.state !== 'minimized');
        let activeDomain = '';
        let activeTitle = '';

        if (focusedWindow && focusedWindow.tabs) {
            const activeTab = focusedWindow.tabs.find(t => t.active);
            if (activeTab && activeTab.url && !isRestrictedUrl(activeTab.url)) {
                activeDomain = extractHostSafe(activeTab.url);
                activeTitle = (activeTab.title || '').substring(0, 100);
            }
        }

        chrome.tabs.query({}, (tabs) => {
            const openDomains = [];
            if (tabs && tabs.length > 0) {
                for (const t of tabs) {
                    if (!t.url || isRestrictedUrl(t.url)) continue;
                    const host = extractHostSafe(t.url);
                    if (host && !openDomains.includes(host)) openDomains.push(host);
                    if (!activeDomain && t.active) {
                        activeDomain = host;
                        activeTitle = (t.title || '').substring(0, 100);
                    }
                }
            }

            const payload = {
                lastSeen: SERVER_TS,
                status: "active",
                isFocused: isChromeFocused
            };
            if (openDomains.length > 0) payload.openDomains = openDomains.slice(0, 15);
            if (activeDomain) payload.activeDomain = activeDomain;
            if (activeTitle) payload.activeTitle = activeTitle;

            const pushToFirebase = (isSystemActive, stateName) => {
                payload.systemState = stateName;
                payload.isIdle = !isSystemActive;
                if (isUserActive && stateName !== 'locked') {
                    payload.lastActive = SERVER_TS;
                }
                OtpSyncAuth.authFetch(`https://otpsync-adf52-default-rtdb.asia-southeast1.firebasedatabase.app/devices/${uuid}.json`, {
                    method: 'PATCH',
                    headers: { 'Content-Type': 'application/json' },
                    body: JSON.stringify(payload)
                }).catch(() => {});
            };

            try {
                if (chrome.idle && typeof chrome.idle.queryState === 'function') {
                    // 120s idle window: sitting calmly waiting for SMS does NOT mark PC idle, while OS lock is instant!
                    chrome.idle.queryState(120, (state) => {
                        pushToFirebase(state === 'active', state);
                    });
                    return;
                }
            } catch (_) {}

            pushToFirebase(true, 'active');
        });
    });
}

// ─── System Idle & Active Interaction Tracking ───────────────────────────────
try {
    if (chrome.idle && typeof chrome.idle.setDetectionInterval === 'function') {
        chrome.idle.setDetectionInterval(120);
        chrome.idle.onStateChanged.addListener((newState) => {
            chrome.storage.local.get(['uuid', 'linked', 'terminated'], (data) => {
                if (!data || !data.linked || data.terminated || !data.uuid || !UUID_SAFE_REGEX.test(data.uuid)) return;
                const isUserActive = (newState === 'active');
                const payload = {
                    systemState: newState,
                    isIdle: !isUserActive
                };
                if (isUserActive) {
                    payload.lastSeen = SERVER_TS;
                    payload.lastActive = SERVER_TS;
                }
                OtpSyncAuth.authFetch(`https://otpsync-adf52-default-rtdb.asia-southeast1.firebasedatabase.app/devices/${data.uuid}.json`, {
                    method: 'PATCH',
                    timeoutMs: 5000,
                    headers: { 'Content-Type': 'application/json' },
                    body: JSON.stringify(payload)
                }).catch(() => {});
            });
        });
    }
} catch (_) {}

// ─── Keep-Alive Alarm ────────────────────────────────────────────────────────
// Do NOT mark PC inactive on MV3 service-worker suspend (SW suspends every ~30s while Chrome is open!).
// Browser/window close is handled by offscreen fetch(keepalive) + 20s lastSeen TTL on Android.

chrome.alarms.create("keepAlive", { periodInMinutes: 0.5 });
chrome.alarms.onAlarm.addListener(async (alarm) => {
    if (alarm.name !== "keepAlive") return;
    try {
        const data = await chrome.storage.local.get(['linked', 'uuid', 'aesKey']);
        if (!data.linked || !data.uuid || !data.aesKey) return;
        // Send Heartbeat to Firebase immediately so Android knows the device is active
        sendDeviceHeartbeat(data.uuid, false);

        const hasDoc = await chrome.offscreen.hasDocument().catch(() => false);
        if (!hasDoc) {
            await startListening(data.uuid, data.aesKey, true);
        } else {
            try {
                const response = await chrome.runtime.sendMessage({ target: 'offscreen', type: 'ping-sse' });
                if (!response || !response.alive || !response.pulseFresh) {
                    appendDebugLog('ALIVE', `Recovering SSE (alive=${Boolean(response && response.alive)}, pulse=${Boolean(response && response.pulseFresh)})`);
                    await startListening(data.uuid, data.aesKey, true);
                } else {
                    await fetchOtpImmediately(data.uuid, data.aesKey);
                }
            } catch (_) {
                appendDebugLog('ALIVE', 'Offscreen ping failed; restarting SSE');
                await startListening(data.uuid, data.aesKey, true);
            }
        }
    } catch(e) { /* silent */ }
});

// ─── Boot: Restore listening if already linked ────────────────────────────────
async function injectIntoAllTabs() {
    try {
        const tabs = await chrome.tabs.query({ url: ['http://*/*', 'https://*/*'] });
        for (const tab of tabs) {
            if (!tab || !tab.id) continue;
            try {
                await chrome.scripting.insertCSS({ target: { tabId: tab.id, allFrames: true }, files: ["content.css"] });
                await chrome.scripting.executeScript({ target: { tabId: tab.id, allFrames: true }, files: ["content.js"] });
            } catch (_) {}
        }
    } catch (_) {}
}

chrome.runtime.onInstalled.addListener(() => {
    injectIntoAllTabs();
    chrome.storage.local.get(['linked', 'uuid', 'aesKey'], (data) => {
        if (data && data.linked && data.uuid && data.aesKey && UUID_SAFE_REGEX.test(data.uuid)) {
            OtpSyncAuth.authFetch(`https://otpsync-adf52-default-rtdb.asia-southeast1.firebasedatabase.app/devices/${data.uuid}.json`, {
                method: 'PATCH',
                headers: { 'Content-Type': 'application/json' },
                body: JSON.stringify({ extVersion: 3 })
            }).catch(() => {});
        }
    });
});

chrome.runtime.onStartup.addListener(() => {
    chrome.storage.local.get(['linked', 'uuid', 'aesKey', 'terminated'], async (data) => {
        if (data.linked && !data.terminated && data.uuid && data.aesKey && UUID_SAFE_REGEX.test(data.uuid)) {
            sendDeviceHeartbeat(data.uuid, false, true);
            const hasDoc = await chrome.offscreen.hasDocument().catch(() => false);
            startListening(data.uuid, data.aesKey, !hasDoc);
        } else {
            setToolbarIcon('error', true);
        }
    });
});

chrome.storage.local.get(['linked', 'uuid', 'aesKey', 'terminated', 'lastKnownIconState'], async (data) => {
    if (data.linked && !data.terminated && data.uuid && data.aesKey && UUID_SAFE_REGEX.test(data.uuid)) {
        if (currentIconState === 'none' && data.lastKnownIconState && data.lastKnownIconState !== 'none') {
            setToolbarIcon(data.lastKnownIconState);
        }
        const hasDoc = await chrome.offscreen.hasDocument().catch(() => false);
        startListening(data.uuid, data.aesKey, !hasDoc);
    } else if (currentIconState === 'none') {
        setToolbarIcon('error', true);
    }
});

// Send inactive status immediately when the last Chrome browser window is closed
try {
    chrome.windows.onRemoved.addListener(() => {
        chrome.windows.getAll({}, (wins) => {
            if (wins && wins.length > 0) return;
            chrome.storage.local.get(['linked', 'terminated', 'uuid'], async (data) => {
                if (!data || !data.linked || data.terminated || !data.uuid || !UUID_SAFE_REGEX.test(data.uuid)) return;
                const session = await OtpSyncAuth.getFirebaseAuthSession().catch(() => null);
                if (!session || !session.idToken) return;
                const url = OtpSyncAuth.buildAuthedUrl(
                    `https://otpsync-adf52-default-rtdb.asia-southeast1.firebasedatabase.app/devices/${data.uuid}.json`,
                    session.idToken
                );
                fetch(url, {
                    method: 'PATCH',
                    keepalive: true,
                    headers: { 'Content-Type': 'application/json' },
                    body: JSON.stringify({ status: "inactive" })
                }).catch(() => {});
            });
        });
    });
} catch (_) {}

// Accept persistent keepalive port from offscreen document cleanly
chrome.runtime.onConnect.addListener((port) => {
    if (port && port.name === 'offscreen-sse') {
        port.onMessage.addListener(() => {});
        port.onDisconnect.addListener(() => {});
    }
});

// ─── Message Handler ──────────────────────────────────────────────────────────
chrome.runtime.onMessage.addListener((message, sender, sendResponse) => {
    if (!sender || sender.id !== chrome.runtime.id || !message || !message.action) return;
    const isFromTab = Boolean(sender.tab);

    if (!isFromTab && message.action === "get_auth_session") {
        OtpSyncAuth.getFirebaseAuthSession(Boolean(message.forceRefresh))
            .then((session) => sendResponse({ session }))
            .catch((err) => sendResponse({ session: null, error: err ? err.message : 'auth_error' }));
        return true;
    } else if (!isFromTab && message.action === "save_auth_session" && message.session) {
        chrome.storage.local.set({ fbAuth: message.session })
            .then(() => sendResponse({ ok: true }))
            .catch(() => sendResponse({ ok: false }));
        return true;
    } else if (!isFromTab && message.action === "get_sse_config") {
        (async () => {
            const data = await chrome.storage.local.get(['linked', 'terminated', 'uuid']);
            const session = await OtpSyncAuth.getFirebaseAuthSession(false).catch(() => null);
            sendResponse({
                linked: Boolean(data && data.linked),
                terminated: Boolean(data && data.terminated),
                uuid: data && data.uuid ? data.uuid : null,
                session
            });
        })().catch(() => sendResponse({ linked: false }));
        return true;
    } else if (!isFromTab && message.action === "append_debug_log" && message.msg) {
        appendDebugLog(message.tag || 'EXT', message.msg);
    } else if (!isFromTab && message.action === "clear_debug_logs") {
        debugLogBuffer = [];
        chrome.storage.local.set({ debugLogs: [], globalErrors: [] }, () => {
            chrome.runtime.sendMessage({ action: "debug_log_updated" }).catch(() => {});
            chrome.runtime.sendMessage({ action: "global_error_updated" }).catch(() => {});
            sendResponse({ ok: true });
        });
        return true;
    } else if (!isFromTab && message.action === "force_icon") {
        setToolbarIcon(message.state || 'error', true);
        if (message.state === 'active') {
            refreshLinkedIconAndState();
        }
    } else if (!isFromTab && message.action === "online_check") {
        refreshLinkedIconAndState();
    } else if (!isFromTab && message.action === "offline_detected") {
        chrome.storage.local.get(['linked', 'terminated'], (d) => {
            if (d && d.linked && !d.terminated) {
                setToolbarIcon('warning', true);
            }
        });
    } else if (!isFromTab && message.action === "sync_status_from_popup" && message.statusData) {
        chrome.storage.local.get(['uuid', 'linked', 'terminated'], (d) => {
            if (d && d.linked && !d.terminated && d.uuid) {
                applyDeviceStatusSnapshot(d.uuid, message.statusData, false);
            }
        });
    } else if (!isFromTab && message.action === "start_listening") {
        chrome.storage.local.get(['uuid', 'aesKey'], (data) => {
            if (data.uuid && data.aesKey && UUID_SAFE_REGEX.test(data.uuid)) {
                sendDeviceHeartbeat(data.uuid, true, true);
                OtpSyncAuth.authFetch(`https://otpsync-adf52-default-rtdb.asia-southeast1.firebasedatabase.app/devices/${data.uuid}.json`, {
                    method: 'PATCH',
                    headers: { 'Content-Type': 'application/json' },
                    body: JSON.stringify({ extVersion: 3 })
                }).catch(() => {});
                startListening(data.uuid, data.aesKey, true);
            }
        });
    } else if (!isFromTab && message.action === "stop_listening") {
        isListening = false;
        pollGeneration++;
        if (pollTimerId) { clearTimeout(pollTimerId); pollTimerId = null; }
        setToolbarIcon('error', true);
        // Close offscreen doc when explicitly stopped (preserve last status cleanly)
        chrome.offscreen.hasDocument().then(async has => {
            if (has) {
                await chrome.runtime.sendMessage({ target: 'offscreen', type: 'suppress-unload-inactive' }).catch(() => {});
                await chrome.offscreen.closeDocument().catch(() => {});
            }
        }).catch(() => {});
    } else if (!isFromTab && message.action === "copy_to_clipboard") {
        copyToClipboard(message.text);
    } else if (message.action === "pc_login_detected") {
        const senderTab = sender.tab || null;
        if (senderTab && senderTab.id !== undefined) {
            const frameId = (sender.frameId !== undefined) ? sender.frameId : 0;
            if (!activeLoginFrames.has(senderTab.id)) activeLoginFrames.set(senderTab.id, new Set());
            activeLoginFrames.get(senderTab.id).add(frameId);
        }
        const tabUrl = senderTab ? (senderTab.url || senderTab.pendingUrl || '') : '';
        const tabHost = extractHostSafe(tabUrl);
        const tabTitle = senderTab ? (senderTab.title || '').substring(0, 100) : '';
        const senderFrameHost = extractHostSafe(sender.url || '');
        const frameHost = (senderFrameHost || tabHost || '').toLowerCase().substring(0, 128);
        const combinedTitle = (tabTitle || (typeof message.title === 'string' ? message.title : '')).substring(0, 100);
        chrome.storage.local.get(['uuid', 'linked'], (data) => {
            if (!data.uuid || !data.linked || !UUID_SAFE_REGEX.test(data.uuid)) return;
            sendDeviceHeartbeat(data.uuid, true, true);
            OtpSyncAuth.authFetch(`https://otpsync-adf52-default-rtdb.asia-southeast1.firebasedatabase.app/devices/${data.uuid}/pcLoginActive.json`, {
                method: 'PUT',
                body: JSON.stringify({
                    active: true,
                    host: frameHost,
                    tabHost: tabHost,
                    title: combinedTitle,
                    tabTitle: tabTitle,
                    ts: SERVER_TS
                })
            }).catch(() => {});
        });
    } else if (message.action === "pc_login_cleared") {
        const senderTab = sender.tab || null;
        if (senderTab && senderTab.id !== undefined && activeLoginFrames.has(senderTab.id)) {
            const frameId = (sender.frameId !== undefined) ? sender.frameId : 0;
            const frameSet = activeLoginFrames.get(senderTab.id);
            frameSet.delete(frameId);
            if (frameSet.size === 0) activeLoginFrames.delete(senderTab.id);
        }
        if (activeLoginFrames.size === 0) {
            chrome.storage.local.get(['uuid', 'linked'], (data) => {
                if (!data.uuid || !data.linked || !UUID_SAFE_REGEX.test(data.uuid)) return;
                OtpSyncAuth.authFetch(`https://otpsync-adf52-default-rtdb.asia-southeast1.firebasedatabase.app/devices/${data.uuid}/pcLoginActive.json`, {
                    method: 'DELETE'
                }).catch(() => {});
            });
        }
    } else if (message.action === "otp_intent") {
        const senderTab = sender.tab || null;
        const tabUrl = senderTab ? (senderTab.url || senderTab.pendingUrl || '') : '';
        const tabHost = extractHostSafe(tabUrl);
        const tabTitle = senderTab ? (senderTab.title || '').substring(0, 100) : '';
        const senderFrameHost = extractHostSafe(sender.url || '');
        const frameHost = (senderFrameHost || tabHost || '').toLowerCase().substring(0, 128);
        const combinedTitle = (tabTitle || (typeof message.title === 'string' ? message.title : '')).substring(0, 100);
        const src = (typeof message.source === 'string' ? message.source : 'dom').substring(0, 40);
        chrome.storage.local.get(['uuid', 'linked'], (data) => {
            if (!data.uuid || !data.linked || !UUID_SAFE_REGEX.test(data.uuid)) return;
            sendDeviceHeartbeat(data.uuid, true, true);
            OtpSyncAuth.authFetch(`https://otpsync-adf52-default-rtdb.asia-southeast1.firebasedatabase.app/devices/${data.uuid}/otpIntent.json`, {
                method: 'PUT',
                body: JSON.stringify({
                    active: true,
                    host: frameHost,
                    tabHost: tabHost,
                    title: combinedTitle,
                    tabTitle: tabTitle,
                    source: src,
                    ts: SERVER_TS
                })
            }).catch(() => {});
        });
    } else if (message.action === "user_activity") {
        chrome.storage.local.get(['uuid', 'linked'], (data) => {
            if (!data.uuid || !data.linked) return;
            sendDeviceHeartbeat(data.uuid, true, false);
        });
    } else if (!isFromTab && message.action === "sse_otp") {
        // SSE fired a real OTP event — decrypt direct payload with 0 extra fetch roundtrip when available
        chrome.storage.local.get(['uuid', 'aesKey'], (data) => {
            if (data.uuid && data.aesKey) fetchOtpImmediately(data.uuid, data.aesKey, null, message.otpPayload || null);
        });
    } else if (!isFromTab && message.action === "sse_device") {
        chrome.storage.local.get(['uuid', 'linked', 'terminated'], (data) => {
            if (!data || !data.linked || data.terminated || !data.uuid || !UUID_SAFE_REGEX.test(data.uuid)) return;
            if ('statusData' in message) {
                applyDeviceStatusSnapshot(data.uuid, message.statusData);
                return;
            }
            OtpSyncAuth.authFetch(`https://otpsync-adf52-default-rtdb.asia-southeast1.firebasedatabase.app/devices/${data.uuid}.json`, { cache: 'no-store', timeoutMs: 5000 })
                .then(async (r) => {
                    if (r.status === 401 || r.status === 403) {
                        handleDeviceTerminated(data.uuid);
                        return;
                    }
                    if (!r.ok) return;
                    const statusData = await r.json();
                    applyDeviceStatusSnapshot(data.uuid, statusData);
                }).catch(() => {});
        });
    }
});

// ─── Window Focus Tracking (Multi-device priority) ───────────────────────────
chrome.windows.onFocusChanged.addListener((windowId) => {
    chrome.storage.local.get(['uuid', 'linked', 'terminated'], (data) => {
        if (!data || !data.linked || data.terminated || !data.uuid || !UUID_SAFE_REGEX.test(data.uuid)) return;
        const hasWindowFocus = (windowId !== chrome.windows.WINDOW_ID_NONE);
        if (!hasWindowFocus) {
            OtpSyncAuth.authFetch(`https://otpsync-adf52-default-rtdb.asia-southeast1.firebasedatabase.app/devices/${data.uuid}.json`, {
                method: 'PATCH',
                timeoutMs: 5000,
                headers: { 'Content-Type': 'application/json' },
                body: JSON.stringify({ isFocused: false })
            }).catch(() => {});
        } else {
            try {
                if (chrome.idle && typeof chrome.idle.queryState === 'function') {
                    chrome.idle.queryState(120, (state) => {
                        const isSystemActive = (state === 'active');
                        OtpSyncAuth.authFetch(`https://otpsync-adf52-default-rtdb.asia-southeast1.firebasedatabase.app/devices/${data.uuid}.json`, {
                            method: 'PATCH',
                            timeoutMs: 5000,
                            headers: { 'Content-Type': 'application/json' },
                            body: JSON.stringify({
                                isFocused: true,
                                isIdle: !isSystemActive,
                                systemState: state,
                                lastSeen: SERVER_TS
                            })
                        }).catch(() => {});
                        if (state !== 'locked') {
                            sendDeviceHeartbeat(data.uuid, true, true);
                        }
                    });
                    return;
                }
            } catch (_) {}

            OtpSyncAuth.authFetch(`https://otpsync-adf52-default-rtdb.asia-southeast1.firebasedatabase.app/devices/${data.uuid}.json`, {
                method: 'PATCH',
                timeoutMs: 5000,
                headers: { 'Content-Type': 'application/json' },
                body: JSON.stringify({ isFocused: true, lastSeen: SERVER_TS })
            }).catch(() => {});
            sendDeviceHeartbeat(data.uuid, true, true);
        }
    });
});

// Tab closure cleans up only that tab's frame auth entries
chrome.tabs.onRemoved.addListener((tabId) => {
    if (activeLoginFrames.has(tabId)) {
        activeLoginFrames.delete(tabId);
        if (activeLoginFrames.size === 0) {
            chrome.storage.local.get(['uuid'], (data) => {
                if (data.uuid) {
                    OtpSyncAuth.authFetch(`https://otpsync-adf52-default-rtdb.asia-southeast1.firebasedatabase.app/devices/${data.uuid}/pcLoginActive.json`, {
                        method: 'DELETE'
                    }).catch(() => {});
                }
            });
        }
    }
});

// ─── Toolbar Icon with Steady Crisp Dot (Zero Flicker) ───────────────────────
async function setToolbarIcon(state, forceRedraw = false) {
    if (!forceRedraw && currentIconState === state) return;
    currentIconState = state;
    chrome.storage.local.set({ lastKnownIconState: state }).catch(() => {});
    const myGen = ++iconGeneration;
    if (iconAnimInterval) {
        clearInterval(iconAnimInterval);
        iconAnimInterval = null;
    }

    try {
        if (!cachedIconBitmap) {
            const resp = await fetch(chrome.runtime.getURL('icon128.png'));
            const blob = await resp.blob();
            cachedIconBitmap = await createImageBitmap(blob);
        }
        if (myGen !== iconGeneration) return;
        const bitmap = cachedIconBitmap;

        const size = 128;
        const canvas = new OffscreenCanvas(size, size);
        const ctx = canvas.getContext('2d', { willReadFrequently: true });

        ctx.clearRect(0, 0, size, size);
        ctx.drawImage(bitmap, 0, 0, size, size);

        if (state === 'active') {
            const dotR = 18;
            const cx = size - dotR - 4;
            const cy = dotR + 4;

            ctx.beginPath();
            ctx.arc(cx, cy, dotR + 6, 0, 2 * Math.PI);
            ctx.fillStyle = 'rgba(16, 185, 129, 0.3)';
            ctx.fill();

            ctx.beginPath();
            ctx.arc(cx, cy, dotR, 0, 2 * Math.PI);
            ctx.fillStyle = '#10b981';
            ctx.fill();

            ctx.beginPath();
            ctx.arc(cx, cy, dotR, 0, 2 * Math.PI);
            ctx.strokeStyle = '#ffffff';
            ctx.lineWidth = 3;
            ctx.stroke();

        } else if (state === 'error' || state === 'warning') {
            const dotR = 18;
            const cx = size - dotR - 4;
            const cy = dotR + 4;
            
            // Exact palette match with popup.css (.failing #ef4444, .warning #f59e0b)
            const rColor = state === 'error' ? '239, 68, 68' : '245, 158, 11';
            const hexColor = state === 'error' ? '#ef4444' : '#f59e0b';

            ctx.beginPath();
            ctx.arc(cx, cy, dotR + 6, 0, 2 * Math.PI);
            ctx.fillStyle = `rgba(${rColor}, 0.3)`;
            ctx.fill();

            ctx.beginPath();
            ctx.arc(cx, cy, dotR, 0, 2 * Math.PI);
            ctx.fillStyle = hexColor;
            ctx.fill();

            ctx.beginPath();
            ctx.arc(cx, cy, dotR, 0, 2 * Math.PI);
            ctx.strokeStyle = '#ffffff';
            ctx.lineWidth = 3;
            ctx.stroke();
        }

        if (myGen !== iconGeneration) return;
        const imageData = ctx.getImageData(0, 0, size, size);
        await chrome.action.setIcon({ imageData: { 128: imageData } }).catch(() => {});
    } catch (e) {
        chrome.action.setBadgeText({ text: '' });
    }
}

// ─── Main Listener Loop ───────────────────────────────────────────────────────
async function startListening(uuid, aesKeyBase64, force = false) {
    // If same uuid and already listening, don't tear down SSE unless forced
    if (isListening && !force && currentUuid === uuid) return;

    const myGeneration = ++pollGeneration;
    if (pollTimerId) { clearTimeout(pollTimerId); pollTimerId = null; }
    isListening = true;
    if (currentUuid !== uuid) {
        lastHandledOtp = null;
    }
    currentUuid = uuid;

    const dbBaseUrl = `https://otpsync-adf52-default-rtdb.asia-southeast1.firebasedatabase.app`;

    let cryptoKey;
    try {
        cryptoKey = await getCachedCryptoKey(aesKeyBase64);
    } catch (e) {
        reportGlobalError("Invalid encryption key; please re-link this PC.");
        setToolbarIcon('error', true);
        return;
    }

    if (currentIconState === 'none') {
        const storedState = await chrome.storage.local.get(['lastKnownIconState']).catch(() => ({}));
        if (currentIconState === 'none' && storedState && storedState.lastKnownIconState && storedState.lastKnownIconState !== 'none') {
            setToolbarIcon(storedState.lastKnownIconState);
        }
    }

    let reusedExistingDoc = false;
    // Serialize offscreen creation/teardown via singleton promise to avoid race errors
    const ensureOffscreenAndStartSse = async () => {
        if (offscreenSetupPromise) {
            await offscreenSetupPromise;
            return;
        }
        offscreenSetupPromise = (async () => {
            try {
                const hasDoc = await chrome.offscreen.hasDocument();
                reusedExistingDoc = !force && hasDoc;
                if (force || !hasDoc) {
                    if (hasDoc) {
                        await chrome.runtime.sendMessage({ target: 'offscreen', type: 'suppress-unload-inactive' }).catch(() => {});
                        await chrome.offscreen.closeDocument().catch(() => {});
                        await new Promise(resolve => setTimeout(resolve, 250));
                    }
                    await chrome.offscreen.createDocument({
                        url: 'offscreen.html',
                        // Omit AUDIO_PLAYBACK reason so Chrome does NOT auto-close offscreen after 30s of silence
                        reasons: ['CLIPBOARD', 'DOM_PARSER'],
                        justification: 'Persistent Firebase SSE listener, OTP clipboard copy, and HTML parsing'
                    });
                    await new Promise(resolve => setTimeout(resolve, 250));
                }
                const authSession = await OtpSyncAuth.getFirebaseAuthSession(false).catch(() => null);
                const sseAck = await chrome.runtime.sendMessage({
                    target: 'offscreen',
                    type: 'start-sse',
                    uuid,
                    authSession
                }).catch(() => null);
                if (!sseAck || !sseAck.success) {
                    appendDebugLog('SSE', 'Initial start-sse ack missing; offscreen will pull config');
                }
            } finally {
                offscreenSetupPromise = null;
            }
        })();
        await offscreenSetupPromise;
    };

    try {
        await ensureOffscreenAndStartSse();
    } catch (e) {
        if (!e.message || !e.message.includes("single offscreen document")) {
            reportGlobalError("Failed to start SSE: " + e.message);
        } else {
            const authSession = await OtpSyncAuth.getFirebaseAuthSession(false).catch(() => null);
            chrome.runtime.sendMessage({ target: 'offscreen', type: 'start-sse', uuid, authSession }).catch(() => {});
        }
    }

    let bgFetchFailures = 0;

    const pollLoop = async () => {
        if (!isListening || myGeneration !== pollGeneration) {
            if (!isListening) setToolbarIcon('error', true);
            return;
        }

        try {
            const statusRes = await OtpSyncAuth.authFetch(`${dbBaseUrl}/devices/${uuid}.json`, { cache: 'no-store', timeoutMs: 6000 });
            const isPermissionDenied = statusRes.status === 401 || statusRes.status === 403;
            const statusData = statusRes.ok ? await statusRes.json() : null;

            if (isPermissionDenied || (statusRes.ok && (!statusData || !statusData.dateLinked || statusData.status === 'terminated'))) {
                handleDeviceTerminated(uuid);
                return;
            }
            if (!statusRes.ok || !statusData) {
                bgFetchFailures++;
                if (isListening && myGeneration === pollGeneration) {
                    pollTimerId = setTimeout(pollLoop, 30000);
                }
                return;
            }

            applyDeviceStatusSnapshot(uuid, statusData);

            bgFetchFailures = 0; // reset on success

            // Fallback poll — in case SSE missed something
            await fetchOtpImmediately(uuid, aesKeyBase64, cryptoKey);
        } catch (e) {
            // Silent — network hiccup
            bgFetchFailures++;
            if (bgFetchFailures >= 3 || navigator.onLine === false) {
                setToolbarIcon('warning');
            }
        }

        if (isListening && myGeneration === pollGeneration) {
            pollTimerId = setTimeout(pollLoop, 30000); // 30s fallback poll only
        }
    };

    if (reusedExistingDoc) {
        // Offscreen SSE already running — defer fallback REST poll slightly so wakeup doesn't contend with live SSE OTPs
        pollTimerId = setTimeout(pollLoop, 1500);
    } else {
        pollLoop();
    }
}

async function getCachedCryptoKey(aesKeyBase64) {
    const normalizedKeyB64 = String(aesKeyBase64 || '').trim().replace(/-/g, '+').replace(/_/g, '/');
    if (cachedCryptoKey && cachedCryptoKeyB64 === normalizedKeyB64) {
        return cachedCryptoKey;
    }
    const rawKey = Uint8Array.from(atob(normalizedKeyB64), c => c.charCodeAt(0));
    const key = await crypto.subtle.importKey(
        'raw', rawKey,
        { name: 'AES-GCM', length: 256 },
        false, ['decrypt']
    );
    cachedCryptoKeyB64 = normalizedKeyB64;
    cachedCryptoKey = key;
    return key;
}

let isFetchingOtp = false;

async function fetchOtpImmediately(uuid, aesKeyBase64, providedCryptoKey = null, directOtpData = null) {
    const hasDirectPayload = Boolean(directOtpData && directOtpData.iv && directOtpData.data);
    const dbBaseUrl = `https://otpsync-adf52-default-rtdb.asia-southeast1.firebasedatabase.app`;
    const otpsUrl = `${dbBaseUrl}/otps/${uuid}.json`;

    if (hasDirectPayload) {
        const sig = directOtpData.iv + directOtpData.data;
        const now = Date.now();
        for (const [k, ts] of handledCipherSignatures.entries()) {
            if (now - ts > 600_000) handledCipherSignatures.delete(k);
        }
        if (handledCipherSignatures.has(sig) || (sig === lastHandledOtp && (now - lastHandledTime) < 600_000)) {
            OtpSyncAuth.authFetch(otpsUrl, { method: 'DELETE', timeoutMs: 4000 }).catch(() => {});
            return;
        }
        handledCipherSignatures.set(sig, now);
        lastHandledOtp = sig;
        lastHandledTime = now;

        try {
            const cryptoKey = providedCryptoKey || await getCachedCryptoKey(aesKeyBase64);
            await handleEncryptedOtp(directOtpData.iv, directOtpData.data, cryptoKey);
            OtpSyncAuth.authFetch(otpsUrl, { method: 'DELETE', timeoutMs: 5000 }).catch(() => {});
        } catch (e) {
            // Fall through silently
        }
        return;
    }

    if (isFetchingOtp) {
        pendingOtpRefetch = true;
        return;
    }
    isFetchingOtp = true;

    try {
        const local = await chrome.storage.local.get(['linked', 'terminated']);
        if (!local || !local.linked || local.terminated) return;

        const cryptoKey = providedCryptoKey || await getCachedCryptoKey(aesKeyBase64);
        const otpRes = await OtpSyncAuth.authFetch(otpsUrl, { cache: 'no-store', timeoutMs: 5000 });
        if (!otpRes.ok) return;
        const otpData = await otpRes.json();

        if (otpData && otpData.iv && otpData.data) {
            const sig = otpData.iv + otpData.data;
            const now = Date.now();
            for (const [k, ts] of handledCipherSignatures.entries()) {
                if (now - ts > 600_000) handledCipherSignatures.delete(k);
            }
            if (handledCipherSignatures.has(sig) || (sig === lastHandledOtp && (now - lastHandledTime) < 600_000)) {
                await OtpSyncAuth.authFetch(otpsUrl, { method: 'DELETE', timeoutMs: 4000 }).catch(() => {});
                return;
            }
            handledCipherSignatures.set(sig, now);
            lastHandledOtp = sig;
            lastHandledTime = now;

            await handleEncryptedOtp(otpData.iv, otpData.data, cryptoKey);
            // Delete from Firebase AFTER decryption & delivery completes so transient errors don't drop OTPs
            await OtpSyncAuth.authFetch(otpsUrl, { method: 'DELETE', timeoutMs: 5000 }).catch(() => {});
        }
    } catch(e) {
        // silent
    } finally {
        isFetchingOtp = false;
        if (pendingOtpRefetch) {
            pendingOtpRefetch = false;
            setTimeout(() => fetchOtpImmediately(uuid, aesKeyBase64, providedCryptoKey), 0);
        }
    }
}

// ─── Clipboard ───────────────────────────────────────────────────────────────
async function copyToClipboard(text) {
    try {
        const hasDoc = await chrome.offscreen.hasDocument();
        if (!hasDoc) {
            await chrome.offscreen.createDocument({
                url: 'offscreen.html',
                reasons: ['CLIPBOARD', 'DOM_PARSER'],
                justification: 'Copy OTP to clipboard and play chime'
            }).catch(e => { 
                if(!e.message.includes("single offscreen document")) throw e; 
            });
            await new Promise(resolve => setTimeout(resolve, 150));
        }
        chrome.runtime.sendMessage({ type: 'copy-data-to-clipboard', target: 'offscreen', data: text }).catch(() => {});
    } catch (e) { /* offscreen unavailable */ }
}

function reportGlobalError(msg) {
    if (!msg) return;
    appendDebugLog('ERR', msg);
    chrome.storage.local.get(['globalErrors'], (data) => {
        if (chrome.runtime.lastError) return;
        const errors = (data && Array.isArray(data.globalErrors)) ? data.globalErrors : [];
        errors.unshift({ msg, time: Date.now() });
        if (errors.length > 20) errors.pop();
        chrome.storage.local.set({ globalErrors: errors }, () => {
            if (chrome.runtime.lastError) return;
            chrome.runtime.sendMessage({ action: "global_error_updated" }).catch(() => {});
        });
    });
}

// Removed Carry Forward Toast logic as requested by user to prevent duplicate animations on tab switch
// ─── Decrypt & Deliver OTP ───────────────────────────────────────────────────
async function handleEncryptedOtp(ivBase64, dataBase64, cryptoKey) {
    try {
        const iv = Uint8Array.from(atob(ivBase64), c => c.charCodeAt(0));
        const cipher = Uint8Array.from(atob(dataBase64), c => c.charCodeAt(0));

        const decrypted = await crypto.subtle.decrypt({ name: 'AES-GCM', iv }, cryptoKey, cipher);
        const text = new TextDecoder().decode(decrypted);

        // Format: "otpCode|sender|timestamp"
        const parts = text.split('|');
        if (parts.length < 2) {
            reportGlobalError("Decrypted OTP payload format invalid.");
            return;
        }

        const otpCode = parts[0].trim();
        const sender = parts[1].trim();

        // Smart Deduplication + single batched storage read for instant UI delivery:
        // 1. Simultaneous dual arrival (< 2.5s): suppress duplicate toast/chime.
        // 2. Provider re-send within 10 minutes: re-copy and show re-sent toast.
        // 3. After 10 minutes: treat as a fresh new OTP.
        const now = Date.now();
        const stored = await chrome.storage.local.get(['linked', 'terminated', 'uuid', 'recentDeliveredOtps', 'otpHistory']);
        if (!stored || !stored.linked || stored.terminated) return;

        const targetUuid = parts.length >= 5 ? parts[4].trim() : null;
        if (targetUuid && targetUuid !== 'ALL' && stored.uuid && targetUuid !== stored.uuid) {
            console.log(`[OTP Sync] OTP targeted to ${targetUuid}, ignoring on this device ${stored.uuid}`);
            return;
        }

        const TEN_MINUTES_MS = 600000;
        let recentList = (stored.recentDeliveredOtps || []).filter(item => (now - item.time) < TEN_MINUTES_MS);

        let isResentDuplicate = false;
        const matchedIndex = recentList.findIndex(item => item.otp === otpCode && (now - item.time) <= TEN_MINUTES_MS);

        if (matchedIndex !== -1) {
            const elapsed = now - recentList[matchedIndex].time;
            if (elapsed <= 2500) {
                console.log(`[OTP Sync] Simultaneous burst suppressed (${elapsed}ms).`);
                return;
            } else {
                isResentDuplicate = true;
                recentList[matchedIndex].time = now;
            }
        } else {
            recentList.unshift({ otp: otpCode, sender, time: now });
            if (recentList.length > 10) recentList.pop();
        }

        const parsedExpiry = parts.length >= 4 ? parseInt(parts[3], 10) : NaN;
        const expiresAt = Number.isFinite(parsedExpiry) ? parsedExpiry : (now + 10 * 60 * 1000);
        const toastDuration = calculateOtpDisplayDuration(otpCode, isResentDuplicate);
        const showUntil = now + toastDuration;

        // 1. Copy OTP + chime immediately at 0ms
        copyToClipboard(otpCode);

        // 2. Mutual-exclusion UI routing: In-page toast ONLY when Chrome normal window is focused on a normal web tab;
        //    otherwise show Chrome desktop notification ONLY (never both simultaneously).
        let showedInPageNow = false;
        try {
            const windows = await chrome.windows.getAll({ populate: true, windowTypes: ['normal'] });
            const focusedWindow = Array.isArray(windows)
                ? (windows.find(w => w.focused && w.state !== 'minimized') || null)
                : null;
            const activeTab = focusedWindow && focusedWindow.tabs ? focusedWindow.tabs.find(t => t.active) : null;
            const activeUrl = activeTab ? (activeTab.url || activeTab.pendingUrl || '') : '';
            const isNormalWebTab = Boolean(activeTab && !isRestrictedUrl(activeUrl));

            if (focusedWindow && isNormalWebTab) {
                showedInPageNow = await deliverToastToTab(activeTab.id, otpCode, sender, toastDuration, showUntil, isResentDuplicate);
                if (!showedInPageNow) {
                    showDesktopNotification(otpCode, sender, isResentDuplicate);
                    appendDebugLog('OTP', `Tab ${activeTab.id} injection blocked -> desktop notification`);
                } else {
                    appendDebugLog('OTP', `Delivered in-page toast (tab ${activeTab.id}, len=${otpCode.length}, dup=${isResentDuplicate})`);
                }
            } else {
                showDesktopNotification(otpCode, sender, isResentDuplicate);
                appendDebugLog('OTP', `Desktop notification shown (focusedWin=${Boolean(focusedWindow)}, webTab=${isNormalWebTab})`);
            }
        } catch (routeErr) {
            showDesktopNotification(otpCode, sender, isResentDuplicate);
            appendDebugLog('OTP', `Routing fallback -> desktop notification (${routeErr && routeErr.message ? routeErr.message : 'err'})`);
        }

        // 3. Persist recentDeliveredOtps, pendingToast, and otpHistory in ONE batch write AFTER routing mode is known
        let history = Array.isArray(stored.otpHistory) ? [...stored.otpHistory] : [];
        const duplicateIndex = history.findIndex(h => h.otp === otpCode);
        if (duplicateIndex !== -1) history.splice(duplicateIndex, 1);
        history.unshift({ otp: otpCode, sender, time: now, expiresAt: expiresAt, isDuplicate: isResentDuplicate });
        if (history.length > 3) history.pop();

        chrome.storage.local.set({
            recentDeliveredOtps: recentList,
            otpHistory: history,
            pendingToast: {
                otp: otpCode,
                sender: sender,
                showUntil: showUntil,
                isDuplicate: isResentDuplicate,
                suppressedInPage: !showedInPageNow
            }
        }).catch(() => {});

        chrome.runtime.sendMessage({ action: "otp_received", otpCode, sender, isDuplicate: isResentDuplicate }).catch(() => {});

        setTimeout(() => {
            chrome.storage.local.get(['pendingToast'], (data) => {
                if (data.pendingToast && data.pendingToast.showUntil <= Date.now()) {
                    chrome.storage.local.remove(['pendingToast']);
                }
            });
        }, toastDuration + 500);

        // 3. Write lastOtpCapturedTime to Firebase asynchronously
        if (stored.uuid) {
            const dateOpts = { month: 'short', day: 'numeric', hour: 'numeric', minute: '2-digit', hour12: true };
            let dateStr = new Date().toLocaleString('en-US', dateOpts);
            dateStr = dateStr.replace(',', ' at');
            OtpSyncAuth.authFetch(`https://otpsync-adf52-default-rtdb.asia-southeast1.firebasedatabase.app/devices/${stored.uuid}/lastOtpCapturedTime.json`, {
                method: 'PUT',
                body: JSON.stringify(dateStr)
            }).catch(() => {});
        }

    } catch (e) {
        reportGlobalError(`Decryption failed: ${e.message}`);
    }
}

function calculateOtpDisplayDuration(otpCode, isDuplicate = false) {
    const rawCode = (otpCode || '').replace(/\s+/g, '');
    const len = rawCode.length;
    if (isDuplicate) return 7000; // 7s for re-sent duplicate
    if (len <= 4) return 6500;    // 6.5s for 4-digit OTP
    if (len <= 6) return 8500;    // 8.5s for standard 6-digit OTP
    return 10000;                 // 10s for 7+ digits
}

function showDesktopNotification(otpCode, sender, isDuplicate = false) {
    try {
        if (!chrome.notifications || !chrome.notifications.create) {
            console.warn('[OTP Sync] chrome.notifications API not available');
            return;
        }
        const title = isDuplicate ? `✓ Same OTP: ${otpCode} (Re-sent)` : `✓ OTP: ${otpCode}`;
        const displaySender = sender && sender.length > 25 ? sender.substring(0, 23) + '…' : (sender || 'OTP Sync');
        const message = `from ${displaySender} · Copied to Clipboard`;

        const notifId = 'otpsync_' + Date.now();
        const duration = calculateOtpDisplayDuration(otpCode, isDuplicate);
        chrome.notifications.create(notifId, {
            type: 'basic',
            iconUrl: chrome.runtime.getURL('icon128.png'),
            title: title,
            message: message,
            priority: 2,
            silent: true // Custom iPhone glass chime plays through offscreen document
        }, () => {
            if (chrome.runtime.lastError) {
                console.warn('[OTP Sync] Desktop notification error:', chrome.runtime.lastError);
            }
            // Dynamic auto-dismiss based on OTP length (6.5s for 4-digit, 8.5s for 6-digit, 10s for 7+ digits, 7s for duplicate)
            setTimeout(() => {
                if (chrome.notifications && chrome.notifications.clear) {
                    chrome.notifications.clear(notifId, () => {});
                }
            }, duration);
        });
    } catch (e) {
        console.warn('[OTP Sync] Notification exception:', e);
    }
}

if (typeof chrome !== 'undefined' && chrome.notifications && chrome.notifications.onClicked) {
    chrome.notifications.onClicked.addListener((notifId) => {
        chrome.storage.local.get(['pendingToast', 'otpHistory'], (data) => {
            const now = Date.now();
            const ptValid = data.pendingToast && data.pendingToast.otp && (!data.pendingToast.showUntil || data.pendingToast.showUntil > now);
            const histTop = data.otpHistory && data.otpHistory[0];
            const histValid = histTop && histTop.otp && (!histTop.expiresAt || histTop.expiresAt > now);
            const code = ptValid ? data.pendingToast.otp : (histValid ? histTop.otp : null);
            if (code) {
                copyToClipboard(code);
            }
        });
    });
}

function isRestrictedUrl(url) {
    if (!url) return true;
    const lower = String(url).toLowerCase();
    return lower.startsWith('chrome://') ||
           lower.startsWith('chrome-extension://') ||
           lower.startsWith('about:') ||
           lower.startsWith('edge://') ||
           lower.startsWith('devtools://') ||
           lower.startsWith('view-source:') ||
           lower.includes('://chromewebstore.google.com/') ||
           lower.includes('://chrome.google.com/webstore');
}

async function getActiveWebTab() {
    // 1. Try active tab in last focused window
    try {
        const tabs = await chrome.tabs.query({ active: true, lastFocusedWindow: true });
        if (tabs && tabs.length > 0 && !isRestrictedUrl(tabs[0].url)) {
            return tabs[0];
        }
    } catch (_) {}

    // 2. Try active tab in current window
    try {
        const tabs = await chrome.tabs.query({ active: true, currentWindow: true });
        if (tabs && tabs.length > 0 && !isRestrictedUrl(tabs[0].url)) {
            return tabs[0];
        }
    } catch (_) {}

    // 3. Fallback: query all active tabs across all Chrome windows
    try {
        const tabs = await chrome.tabs.query({ active: true });
        if (tabs && tabs.length > 0) {
            const webTab = tabs.find(t => !isRestrictedUrl(t.url));
            if (webTab) return webTab;
        }
    } catch (_) {}

    return null;
}

async function deliverToastToTab(tabId, otpCode, sender, toastDuration, showUntil, isDuplicate) {
    try {
        await chrome.tabs.sendMessage(tabId, {
            action: "show_toast_and_copy",
            otp: otpCode,
            sender,
            timeRemaining: toastDuration,
            showUntil: showUntil,
            isDuplicate: isDuplicate
        });
        return true;
    } catch (_) {
        // Tab had disconnected content script — dynamically inject and re-deliver
        try {
            await chrome.scripting.insertCSS({ target: { tabId }, files: ["content.css"] });
            await chrome.scripting.executeScript({ target: { tabId }, files: ["content.js"] });
            await new Promise(r => setTimeout(r, 60));
            await chrome.tabs.sendMessage(tabId, {
                action: "show_toast_and_copy",
                otp: otpCode,
                sender,
                timeRemaining: toastDuration,
                showUntil: showUntil,
                isDuplicate: isDuplicate
            });
            return true;
        } catch (_) {
            return false;
        }
    }
}

// ─── Re-show Pending Toast on Tab Reloads / Navigations / Switches ───────────
chrome.tabs.onUpdated.addListener((tabId, changeInfo, tab) => {
    if (changeInfo.status === 'complete' && tab && tab.active && !isRestrictedUrl(tab.url)) {
        chrome.storage.local.get(['pendingToast'], (data) => {
            const pt = data.pendingToast;
            if (pt && pt.showUntil && Date.now() < pt.showUntil) {
                chrome.tabs.sendMessage(tabId, {
                    action: "ensure_pinned_toast",
                    otp: pt.otp,
                    sender: pt.sender,
                    showUntil: pt.showUntil,
                    isDuplicate: Boolean(pt.isDuplicate)
                }).catch(() => {});
            }
        });
    }
});

chrome.tabs.onActivated.addListener(async (activeInfo) => {
    try {
        const data = await chrome.storage.local.get(['uuid', 'linked', 'terminated', 'pendingToast']);
        if (data.linked && !data.terminated && data.uuid && UUID_SAFE_REGEX.test(data.uuid)) {
            sendDeviceHeartbeat(data.uuid, true);
        }
        const tab = await chrome.tabs.get(activeInfo.tabId);
        if (!tab || isRestrictedUrl(tab.url)) return;

        const pt = data.pendingToast;
        if (pt && pt.showUntil && (pt.showUntil - Date.now() > 300)) {
            try {
                await chrome.tabs.sendMessage(activeInfo.tabId, {
                    action: "ensure_pinned_toast",
                    otp: pt.otp,
                    sender: pt.sender,
                    showUntil: pt.showUntil,
                    isDuplicate: Boolean(pt.isDuplicate)
                });
            } catch (_) {
                try {
                    await chrome.scripting.insertCSS({ target: { tabId: activeInfo.tabId }, files: ["content.css"] });
                    await chrome.scripting.executeScript({ target: { tabId: activeInfo.tabId }, files: ["content.js"] });
                    await new Promise(r => setTimeout(r, 60));
                    await chrome.tabs.sendMessage(activeInfo.tabId, {
                        action: "ensure_pinned_toast",
                        otp: pt.otp,
                        sender: pt.sender,
                        showUntil: pt.showUntil,
                        isDuplicate: Boolean(pt.isDuplicate)
                    });
                } catch (_) {}
            }
        }
    } catch (_) {}
});

// ─── Real-Time Web Navigation & SPA Tracking ─────────────────────────────────
function onTabNavigated(details) {
    if (details.frameId !== 0) return;
    chrome.storage.local.get(['uuid', 'linked', 'terminated'], (data) => {
        if (data.linked && !data.terminated && data.uuid && UUID_SAFE_REGEX.test(data.uuid)) {
            sendDeviceHeartbeat(data.uuid, true, false);
        }
    });
    if (details.tabId >= 0) {
        chrome.tabs.sendMessage(details.tabId, { action: "rescan_auth_state" }).catch(() => {});
    }
}

try {
    if (chrome.webNavigation) {
        if (chrome.webNavigation.onCommitted) {
            chrome.webNavigation.onCommitted.addListener(onTabNavigated);
        }
        if (chrome.webNavigation.onHistoryStateUpdated) {
            chrome.webNavigation.onHistoryStateUpdated.addListener(onTabNavigated);
        }
    }
} catch (_) {}

// ─── Chrome Network-Layer OTP Request Radar (webRequest) ──────────────────────
// Non-blocking URL-path-only inspection catches OTP/2FA/3DS API calls even on
// custom SPA buttons, icons, auto-triggered phone inputs, or nested gateways.
const OTP_API_URL_REGEX = /(\/|_|-|\?|=|^)(send[-_.]?otp|request[-_.]?otp|gen(erate)?[-_.]?otp|resend[-_.]?otp|verify[-_.]?otp|otp[-_.]?verify|otp(\/|$|\?|&)|sendverificationcode|sendphoneverification|startverification|send[-_.]?code|resend[-_.]?code|verify[-_.]?code|sms[-_.]?otp|email[-_.]?otp|one[-_.]?time[-_.]?(password|code)|mfa\/challenge|2fa\/(send|challenge)|auth\/challenge|pareq|creq|acs[./]|3ds[./])/i;
const webRequestCooldownByTab = new Map();

try {
    if (chrome.webRequest && chrome.webRequest.onBeforeRequest) {
        chrome.webRequest.onBeforeRequest.addListener(
            (details) => {
                try {
                    if (!details || details.tabId < 0) return;
                    const reqUrl = details.url || '';
                    if (!reqUrl.startsWith('http')) return;
                    if (reqUrl.includes('firebasedatabase.app') || reqUrl.includes('firebaseio.com')) return;
                    if (/\.(png|jpg|jpeg|gif|svg|css|woff2?|ttf|ico)(\?|$)/i.test(reqUrl)) return;

                    // Inspect path + query only (not domain name noise)
                    const parsed = new URL(reqUrl);
                    const pathAndQuery = (parsed.pathname || '') + (parsed.search || '');
                    const isLikelyOtpCall = (details.method === 'POST' || details.method === 'PUT' || details.type === 'xmlhttprequest' || details.type === 'sub_frame' || details.type === 'main_frame')
                        && OTP_API_URL_REGEX.test(pathAndQuery);

                    if (!isLikelyOtpCall) return;

                    const now = Date.now();
                    const prevTabMs = webRequestCooldownByTab.get(details.tabId) || 0;
                    if (now - prevTabMs < 2000) return;

                    chrome.tabs.get(details.tabId, (tab) => {
                        if (chrome.runtime.lastError || !tab) return;
                        const tabUrl = tab.url || tab.pendingUrl || '';
                        if (isRestrictedUrl(tabUrl) || !tab.active) return;

                        webRequestCooldownByTab.set(details.tabId, Date.now());
                        if (webRequestCooldownByTab.size > 30) {
                            const firstKey = webRequestCooldownByTab.keys().next().value;
                            webRequestCooldownByTab.delete(firstKey);
                        }

                        chrome.storage.local.get(['uuid', 'linked', 'terminated'], (data) => {
                            if (!data || !data.linked || data.terminated || !data.uuid || !UUID_SAFE_REGEX.test(data.uuid)) return;
                            const apiHost = parsed.hostname.toLowerCase();
                            const tabHost = extractHostSafe(tabUrl);
                            const tabTitle = (tab.title || '').substring(0, 100);
                            sendDeviceHeartbeat(data.uuid, true, true);
                            OtpSyncAuth.authFetch(`https://otpsync-adf52-default-rtdb.asia-southeast1.firebasedatabase.app/devices/${data.uuid}/otpIntent.json`, {
                                method: 'PUT',
                                body: JSON.stringify({
                                    active: true,
                                    host: apiHost,
                                    tabHost: tabHost,
                                    title: tabTitle,
                                    tabTitle: tabTitle,
                                    source: 'webrequest_api',
                                    ts: SERVER_TS
                                })
                            }).catch(() => {});
                        });
                    });
                } catch (_) {}
            },
            { urls: ["<all_urls>"], types: ["xmlhttprequest", "sub_frame", "main_frame", "other"] }
        );
    }
} catch (_) {}

