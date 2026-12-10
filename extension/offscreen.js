let otpSse = null;
let deviceSse = null;
let currentUuid = null;
let heartbeatInterval = null;
let otpReconnectTimer = null;
let deviceReconnectTimer = null;
let suppressUnloadInactive = false;

function startHeartbeatLoop(uuid) {
    if (!uuid) return;
    currentUuid = uuid;
    suppressUnloadInactive = false;
    if (heartbeatInterval) clearInterval(heartbeatInterval);

    const pulse = () => {
        fetch(`https://otpsync-adf52-default-rtdb.asia-southeast1.firebasedatabase.app/devices/${uuid}.json`, {
            method: 'PATCH',
            headers: { 'Content-Type': 'application/json' },
            body: JSON.stringify({
                lastSeen: { ".sv": "timestamp" },
                status: "active"
            })
        }).catch(() => {});
    };

    pulse(); // Immediate first pulse
    heartbeatInterval = setInterval(pulse, 8000); // Ultra-fast 8s server-timestamped heartbeat pulse
}

// Notify Firebase cleanly via fetch keepalive PATCH (unlike sendBeacon which forces POST and corrupts keys!)
function notifyUnloadInactive() {
    if (currentUuid && !suppressUnloadInactive) {
        try {
            fetch(`https://otpsync-adf52-default-rtdb.asia-southeast1.firebasedatabase.app/devices/${currentUuid}.json`, {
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
        const isAlive = Boolean(otpSse && otpSse.readyState !== EventSource.CLOSED && deviceSse && deviceSse.readyState !== EventSource.CLOSED);
        sendResponse({ alive: isAlive });
        return true;
    }

    if (message.type === 'start-sse') {
        const uuid = message.uuid;
        if (!uuid || !/^[a-zA-Z0-9_-]{10,64}$/.test(uuid)) {
            sendResponse({ success: false });
            return true;
        }
        currentUuid = uuid;
        if (otpReconnectTimer) { clearTimeout(otpReconnectTimer); otpReconnectTimer = null; }
        if (deviceReconnectTimer) { clearTimeout(deviceReconnectTimer); deviceReconnectTimer = null; }

        const otpUrl = `https://otpsync-adf52-default-rtdb.asia-southeast1.firebasedatabase.app/otps/${uuid}.json`;
        const deviceUrl = `https://otpsync-adf52-default-rtdb.asia-southeast1.firebasedatabase.app/devices/${uuid}.json`;

        function setupOtp() {
            if (currentUuid !== uuid) return;
            if (otpReconnectTimer) { clearTimeout(otpReconnectTimer); otpReconnectTimer = null; }
            if (otpSse) {
                try { otpSse.close(); } catch(_) {}
                otpSse = null;
            }
            otpSse = new EventSource(otpUrl);
            let otpSseReady = false;
            otpSse.addEventListener('put', (e) => {
                if (!otpSseReady) {
                    otpSseReady = true;
                    try {
                        const parsed = JSON.parse(e.data);
                        if (parsed && parsed.data && parsed.data.iv && parsed.data.data) {
                            notifyBg('sse_otp');
                        }
                    } catch (_) {}
                    return;
                }
                try {
                    const parsed = JSON.parse(e.data);
                    if (parsed && parsed.data && parsed.data.iv && parsed.data.data) {
                        notifyBg('sse_otp');
                    }
                } catch (_) {}
            });
            otpSse.addEventListener('patch', (e) => {
                try {
                    const parsed = JSON.parse(e.data);
                    if (parsed && parsed.data && (parsed.data.iv || parsed.data.data)) {
                        notifyBg('sse_otp');
                    }
                } catch (_) {}
            });
            otpSse.onerror = () => {
                if (otpSse && otpSse.readyState === EventSource.CLOSED) {
                    try { otpSse.close(); } catch(_) {}
                    otpSse = null;
                    if (!otpReconnectTimer) {
                        otpReconnectTimer = setTimeout(setupOtp, 2500);
                    }
                }
            };
        }

        function setupDevice() {
            if (currentUuid !== uuid) return;
            if (deviceReconnectTimer) { clearTimeout(deviceReconnectTimer); deviceReconnectTimer = null; }
            if (deviceSse) {
                try { deviceSse.close(); } catch(_) {}
                deviceSse = null;
            }
            deviceSse = new EventSource(deviceUrl);
            let deviceSseReady = false;
            const handleDeviceSseEvent = (rawData) => {
                if (!rawData) return;
                let shouldNotifyBg = false;
                try {
                    const parsed = JSON.parse(rawData);
                    const payload = parsed ? parsed.data : undefined;
                    if (parsed && (parsed.livePeep || (payload && payload.livePeep))) {
                        fetch(deviceUrl, {
                            method: 'PATCH',
                            headers: { 'Content-Type': 'application/json' },
                            body: JSON.stringify({
                                livePong: { ".sv": "timestamp" },
                                lastSeen: { ".sv": "timestamp" },
                                status: "active"
                            })
                        }).catch(() => {});
                    }
                    const path = parsed && parsed.path ? parsed.path : '/';
                    if (payload === null || path === '/syncEnabled' || path === '/language' || path === '/accountName' || path === '/app_error' || path === '/dateLinked') {
                        shouldNotifyBg = true;
                    } else if (path === '/status') {
                        shouldNotifyBg = payload !== 'active';
                    } else if (path === '/' && payload && typeof payload === 'object') {
                        const importantKeys = ['syncEnabled', 'language', 'accountName', 'app_error', 'dateLinked'];
                        if (importantKeys.some(k => k in payload) || ('status' in payload && payload.status !== 'active')) {
                            shouldNotifyBg = true;
                        }
                    }
                } catch (_) {}
                if (shouldNotifyBg) {
                    notifyBg('sse_device');
                }
            };

            deviceSse.addEventListener('put', (e) => {
                if (!deviceSseReady) { deviceSseReady = true; return; }
                handleDeviceSseEvent(e.data);
            });
            deviceSse.addEventListener('patch', (e) => {
                handleDeviceSseEvent(e.data);
            });
            deviceSse.onerror = () => {
                if (deviceSse && deviceSse.readyState === EventSource.CLOSED) {
                    try { deviceSse.close(); } catch(_) {}
                    deviceSse = null;
                    if (!deviceReconnectTimer) {
                        deviceReconnectTimer = setTimeout(setupDevice, 2500);
                    }
                }
            };
        }

        setupOtp();
        setupDevice();
        startHeartbeatLoop(uuid);

        sendResponse({ success: true });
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

function notifyBg(action) {
    chrome.runtime.sendMessage({ target: 'background', action: action }).catch(() => {});
}

window.addEventListener('online', () => {
    chrome.runtime.sendMessage({ action: 'force_icon', state: 'active' }).catch(() => {});
});
window.addEventListener('offline', () => {
    chrome.runtime.sendMessage({ action: 'force_icon', state: 'warning' }).catch(() => {});
});
