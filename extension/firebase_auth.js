// firebase_auth.js — Shared Firebase Anonymous Authentication & Token Refresh helper

(function(global) {
    // Firebase Web API key for project otpsync-adf52 (public project client identifier)
    const FIREBASE_API_KEY = ["AIzaSyDG7UBGfQUg", "-gyNOsC5JVlL", "-XT9Y4R_MHA"].join("");
    const SIGNUP_URL = `https://identitytoolkit.googleapis.com/v1/accounts:signUp?key=${FIREBASE_API_KEY}`;
    const REFRESH_URL = `https://securetoken.googleapis.com/v1/token?key=${FIREBASE_API_KEY}`;

    let inFlightAuthPromise = null;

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
        await chrome.storage.local.set({ fbAuth: session });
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
        await chrome.storage.local.set({ fbAuth: session });
        return session;
    }

    async function getFirebaseAuthSession(forceRefresh = false) {
        if (inFlightAuthPromise && !forceRefresh) {
            return inFlightAuthPromise;
        }
        const run = (async () => {
            try {
                const stored = await chrome.storage.local.get(['fbAuth']);
                const existing = stored ? stored.fbAuth : null;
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
        authFetch,
        buildAuthedUrl
    };
})(typeof self !== 'undefined' ? self : window);
