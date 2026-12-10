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

    async function signInAnonymously() {
        const res = await fetch(SIGNUP_URL, {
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
        const res = await fetch(REFRESH_URL, {
            method: 'POST',
            headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
            body
        });
        if (!res.ok) {
            throw new Error(`Token refresh failed (${res.status})`);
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
                    } catch (_) {
                        if (forceRefresh && existing.uid) {
                            // Only create a brand-new uid if refresh token is permanently invalid
                            return await signInAnonymously();
                        }
                        if (existing.uid && existing.idToken && now < (existing.expiresAt || 0)) {
                            return existing;
                        }
                    }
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
        let res = await fetch(buildAuthedUrl(url, session.idToken), options);
        if (res.status === 401) {
            try {
                session = await getFirebaseAuthSession(true);
                if (session && session.idToken) {
                    res = await fetch(buildAuthedUrl(url, session.idToken), options);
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
