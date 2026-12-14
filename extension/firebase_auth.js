// firebase_auth.js — Shared Firebase Anonymous Authentication & Token Refresh helper

(function(global) {
    // Firebase Web API key for project otpsync-adf52 (public project client identifier)
    const FIREBASE_API_KEY = ["AIzaSyDG7UBGfQUg", "-gyNOsC5JVlL", "-XT9Y4R_MHA"].join("");
    const SIGNUP_URL = `https://identitytoolkit.googleapis.com/v1/accounts:signUp?key=${FIREBASE_API_KEY}`;
    const REFRESH_URL = `https://securetoken.googleapis.com/v1/token?key=${FIREBASE_API_KEY}`;

    const hasChromeStorage = typeof chrome !== 'undefined' && Boolean(chrome.storage && chrome.storage.local);
    let inFlightAuthPromise = null;
    let memSession = null;

    function logAuthDebug(msg) {
        try {
            if (!msg) return;
            if (typeof global.__otpSyncAppendLog === 'function') {
                global.__otpSyncAppendLog('AUTH', msg);
            } else if (!hasChromeStorage && typeof chrome !== 'undefined' && chrome.runtime && chrome.runtime.sendMessage) {
                chrome.runtime.sendMessage({ target: 'background', action: 'append_debug_log', tag: 'AUTH', msg }).catch(() => {});
            }
        } catch (_) {}
    }

    function setMemorySession(session) {
        if (session && session.uid && session.idToken) {
            memSession = session;
        }
    }

    async function readStoredSession() {
        if (hasChromeStorage) {
            const stored = await chrome.storage.local.get(['fbAuth']);
            if (stored && stored.fbAuth) {
                memSession = stored.fbAuth;
                return stored.fbAuth;
            }
            return memSession;
        }
        // MV3 offscreen documents do not expose chrome.storage; pull canonical session from background SW
        if (typeof chrome !== 'undefined' && chrome.runtime && chrome.runtime.sendMessage) {
            try {
                const resp = await chrome.runtime.sendMessage({
                    target: 'background',
                    action: 'get_auth_session',
                    forceRefresh: false
                });
                if (resp && resp.session && resp.session.idToken) {
                    memSession = resp.session;
                    return resp.session;
                }
            } catch (err) {
                logAuthDebug('Offscreen session pull failed: ' + (err && err.message ? err.message : 'unknown'));
            }
        }
        return memSession;
    }

    async function writeStoredSession(session) {
        memSession = session;
        if (hasChromeStorage) {
            await chrome.storage.local.set({ fbAuth: session });
        } else if (typeof chrome !== 'undefined' && chrome.runtime && chrome.runtime.sendMessage) {
            chrome.runtime.sendMessage({
                target: 'background',
                action: 'save_auth_session',
                session
            }).catch(() => {});
        }
    }

    function buildAuthedUrl(url, idToken) {
        if (!idToken) return url;
        const sep = url.includes('?') ? '&' : '?';
        return `${url}${sep}auth=${encodeURIComponent(idToken)}`;
    }

    async function fetchWithTimeout(resourceUrl, options = {}) {
        const timeoutMs = typeof options.timeoutMs === 'number' ? options.timeoutMs : 6500;
        const controller = new AbortController();
        const timer = setTimeout(() => controller.abort(), timeoutMs);
        try {
            const fetchOpts = { ...options };
            delete fetchOpts.timeoutMs;
            fetchOpts.signal = options.signal || controller.signal;
            return await fetch(resourceUrl, fetchOpts);
        } finally {
            clearTimeout(timer);
        }
    }

    async function signInAnonymously() {
        const res = await fetchWithTimeout(SIGNUP_URL, {
            method: 'POST',
            headers: { 'Content-Type': 'application/json' },
            body: JSON.stringify({ returnSecureToken: true })
        });
        if (!res.ok) {
            logAuthDebug(`Anonymous sign-in HTTP ${res.status}`);
            throw new Error(`Anonymous sign-in failed (${res.status})`);
        }
        const data = await res.json();
        if (!data || !data.idToken || !data.localId) {
            throw new Error('Malformed Firebase Auth response');
        }
        const expiresSec = parseInt(data.expiresIn || '3600', 10);
        const session = {
            uid: data.localId,
            idToken: data.idToken,
            refreshToken: data.refreshToken || '',
            expiresAt: Date.now() + (Number.isFinite(expiresSec) ? expiresSec : 3600) * 1000
        };
        await writeStoredSession(session);
        logAuthDebug(`Signed in anonymously (${session.uid.slice(0, 6)}…)`);
        return session;
    }

    async function refreshSession(refreshToken) {
        const body = `grant_type=refresh_token&refresh_token=${encodeURIComponent(refreshToken)}`;
        const res = await fetchWithTimeout(REFRESH_URL, {
            method: 'POST',
            headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
            body
        });
        if (!res.ok) {
            let errorCode = '';
            try {
                const errBody = await res.json();
                errorCode = (errBody && errBody.error && errBody.error.message) ? String(errBody.error.message) : '';
            } catch (_) {}
            logAuthDebug(`Token refresh HTTP ${res.status} ${errorCode}`);
            const err = new Error(`Token refresh failed (${res.status}${errorCode ? ': ' + errorCode : ''})`);
            err.permanent = res.status === 400 && (
                errorCode.includes('INVALID_REFRESH_TOKEN') ||
                errorCode.includes('TOKEN_EXPIRED') ||
                errorCode.includes('USER_DISABLED') ||
                errorCode.includes('USER_NOT_FOUND')
            );
            throw err;
        }
        const data = await res.json();
        if (!data || !data.id_token || !data.user_id) {
            throw new Error('Malformed Firebase token refresh response');
        }
        const expiresSec = parseInt(data.expires_in || '3600', 10);
        const session = {
            uid: data.user_id,
            idToken: data.id_token,
            refreshToken: data.refresh_token || refreshToken,
            expiresAt: Date.now() + (Number.isFinite(expiresSec) ? expiresSec : 3600) * 1000
        };
        await writeStoredSession(session);
        return session;
    }

    async function getFirebaseAuthSession(forceRefresh = false) {
        if (inFlightAuthPromise && !forceRefresh) {
            return inFlightAuthPromise;
        }
        const run = (async () => {
            try {
                if (!hasChromeStorage && forceRefresh && typeof chrome !== 'undefined' && chrome.runtime && chrome.runtime.sendMessage) {
                    try {
                        const resp = await chrome.runtime.sendMessage({
                            target: 'background',
                            action: 'get_auth_session',
                            forceRefresh: true
                        });
                        if (resp && resp.session && resp.session.idToken) {
                            memSession = resp.session;
                            return resp.session;
                        }
                    } catch (_) {}
                }

                const existing = await readStoredSession();
                const now = Date.now();
                if (
                    existing &&
                    existing.uid &&
                    existing.idToken &&
                    !forceRefresh &&
                    now < (existing.expiresAt || 0) - 300_000
                ) {
                    return existing;
                }
                if (!hasChromeStorage && existing && existing.uid && existing.idToken && !forceRefresh && now < (existing.expiresAt || 0)) {
                    return existing;
                }
                if (existing && existing.refreshToken) {
                    try {
                        return await refreshSession(existing.refreshToken);
                    } catch (err) {
                        // Never rotate anonymous UID on transient offline/network/5xx errors;
                        // doing so would break RTDB access (extUid mismatch) when internet returns.
                        if (err && err.permanent) {
                            return await signInAnonymously();
                        }
                        if (existing.uid && existing.idToken && now < (existing.expiresAt || 0)) {
                            return existing;
                        }
                        throw err;
                    }
                }
                if (existing && existing.uid && existing.idToken) {
                    return existing;
                }
                if (!hasChromeStorage) {
                    // Wait for background SW to mint/provide canonical anonymous UID rather than minting a mismatched UID
                    throw new Error('Offscreen waiting for canonical auth session from background');
                }
                return await signInAnonymously();
            } finally {
                if (inFlightAuthPromise === run) {
                    inFlightAuthPromise = null;
                }
            }
        })();
        if (!forceRefresh) {
            inFlightAuthPromise = run;
        }
        return run;
    }

    async function authFetch(url, options = {}) {
        let session = await getFirebaseAuthSession(false).catch(() => null);
        if (!session || !session.idToken) {
            throw new Error('Firebase auth unavailable');
        }
        let res = await fetchWithTimeout(buildAuthedUrl(url, session.idToken), options);
        if (res.status === 401) {
            try {
                session = await getFirebaseAuthSession(true);
                if (session && session.idToken) {
                    res = await fetchWithTimeout(buildAuthedUrl(url, session.idToken), options);
                }
            } catch (_) {}
        }
        return res;
    }

    global.OtpSyncAuth = {
        getFirebaseAuthSession,
        setMemorySession,
        authFetch,
        buildAuthedUrl
    };
})(typeof self !== 'undefined' ? self : window);
