// content.js — OTP Sync Companion
// CSS is injected via content.css (manifest), NOT inline here.
(function() {
    if (window.__otpsync_loaded && typeof window.__otpsync_isAlive === 'function' && window.__otpsync_isAlive()) {
        if (typeof window.__otpsync_checkToast === 'function') {
            window.__otpsync_checkToast();
        }
        return;
    }
    window.__otpsync_loaded = true;
    const isExtContextAlive = () => {
        try { return Boolean(chrome && chrome.runtime && chrome.runtime.id); } catch (_) { return false; }
    };
    window.__otpsync_isAlive = isExtContextAlive;

const IS_TOP_FRAME = (() => {
    try { return window.self === window.top; } catch (_) { return false; }
})();

// ─── Pinned Toast Engine: Seamlessly pinned across all tabs like a sticky navbar ───
let currentToastTimer = null;
let transitionSwapTimer = null;
let clickDismissTimer = null;
let isDismissing = false;
let snapGen = 0;
let suppressStorageDismissUntil = 0;
let currentToastOtp = '';

function checkAndDisplayPendingToast() {
    if (!IS_TOP_FRAME || document.hidden) return; // Never render on iframes or hidden/background tabs
    try {
        chrome.storage.local.get(['pendingToast'], (data) => {
            if (chrome.runtime.lastError || document.hidden) return;
            const pt = data.pendingToast;
            if (pt && !pt.suppressedInPage && pt.showUntil && pt.showUntil > Date.now()) {
                renderPinnedToast(pt.otp, pt.sender, pt.showUntil, Boolean(pt.isDuplicate), false, pt.channels || '', pt.labels || null, pt.recopiedChannel || '');
            } else {
                dismissToast(false);
            }
        });
    } catch (e) { }
}

if (IS_TOP_FRAME) {
    if (document.readyState === 'loading') {
        document.addEventListener('DOMContentLoaded', checkAndDisplayPendingToast);
    } else {
        checkAndDisplayPendingToast();
    }

    // Sync across tabs immediately via storage changes
    chrome.storage.onChanged.addListener((changes, area) => {
        if (area === 'local' && changes.pendingToast) {
            const pt = changes.pendingToast.newValue;
            if (pt && pt.showUntil && pt.showUntil > Date.now()) {
                if (document.hidden || pt.suppressedInPage) return; // Never render on hidden tabs or when desktop notification handled it
                const oldPt = changes.pendingToast.oldValue;
                const isNewToast = !oldPt || oldPt.otp !== pt.otp || (!oldPt.channels && !pt.channels && oldPt.showUntil !== pt.showUntil);
                renderPinnedToast(pt.otp, pt.sender, pt.showUntil, Boolean(pt.isDuplicate), isNewToast, pt.channels || '', pt.labels || null, pt.recopiedChannel || '');
            } else if (!isDismissing && Date.now() > suppressStorageDismissUntil) {
                dismissToast(false);
            }
        }
    });
}

document.addEventListener('visibilitychange', () => {
    if (document.visibilityState === 'visible') {
        if (IS_TOP_FRAME) checkAndDisplayPendingToast();
        // Immediately re-scan auth & OTP state when user returns to this tab
        scheduleAuthAndOtpScan(50);
        reportUserActivity(true);
    } else {
        // Tab is hidden (user switched away): remove toast from this inactive tab immediately
        if (IS_TOP_FRAME && !isDismissing && Date.now() > suppressStorageDismissUntil) dismissToast(false);
    }
});

window.addEventListener('pagehide', () => {
    if (hasSignaledLogin) {
        hasSignaledLogin = false;
        safeSendMessage({ action: "pc_login_cleared" });
    }
});

// ─── Message Listener: Show Toast & Copy & Re-scan ───────────────────────────
{
    chrome.runtime.onMessage.addListener((request, sender, sendResponse) => {
        if (!sender || sender.id !== chrome.runtime.id || !request) return;
        if (request.action === "rescan_auth_state") {
            scheduleAuthAndOtpScan(10);
            sendResponse({ success: true });
            return true;
        }
        if (!IS_TOP_FRAME) return;
        if (request.action === "show_toast_and_copy") {
            renderPinnedToast(
                request.otp,
                request.sender,
                request.showUntil,
                Boolean(request.isDuplicate),
                true,
                request.channels || '',
                request.labels || null,
                request.recopiedChannel || ''
            );
            sendResponse({ success: true });
            return true;
        }

        if (request.action === "update_toast_channels") {
            const toast = document.getElementById('otpsync-toast');
            if (toast && currentToastOtp === request.otp && !isDismissing) {
                const displaySender = request.sender && request.sender.length > 25 ? request.sender.substring(0, 23) + '…' : (request.sender || 'OTP Sync');
                const senderNode = toast.querySelector('.mailsync-toast-sender');
                const fromPrefix = toast.dataset.fromLabel || 'from';
                if (senderNode && request.channels) {
                    senderNode.textContent = `${fromPrefix} ${displaySender} · ${request.channels}`;
                }
                if (request.showUntil && request.showUntil > Date.now()) {
                    toast.dataset.showUntil = String(request.showUntil);
                    if (currentToastTimer) clearTimeout(currentToastTimer);
                    currentToastTimer = setTimeout(() => {
                        dismissToast(true);
                    }, Math.max(500, request.showUntil - Date.now()));
                }
            }
            sendResponse({ success: true });
            return true;
        }

        if (request.action === "ensure_pinned_toast") {
            renderPinnedToast(
                request.otp,
                request.sender,
                request.showUntil,
                Boolean(request.isDuplicate),
                false,
                request.channels || '',
                request.labels || null,
                request.recopiedChannel || ''
            );
            sendResponse({ success: true });
            return true;
        }
    });
}

function dismissToast(withAnimation = true) {
    if (clickDismissTimer) {
        clearTimeout(clickDismissTimer);
        clickDismissTimer = null;
    }
    if (transitionSwapTimer) {
        clearTimeout(transitionSwapTimer);
        transitionSwapTimer = null;
    }
    if (currentToastTimer) {
        clearTimeout(currentToastTimer);
        currentToastTimer = null;
    }
    const existing = document.getElementById('otpsync-toast');
    if (!existing) return;

    if (withAnimation && !isDismissing && !document.hidden) {
        isDismissing = true;
        currentToastOtp = '';
        snapThanos(existing);
    } else {
        snapGen++;
        currentToastOtp = '';
        existing.remove();
        isDismissing = false;
    }
}

function renderPinnedToast(otp, sender, showUntil, isDuplicate = false, shouldSlideIn = false, channels = '', labels = null, recopiedChannel = '') {
    const calculatedRemaining = showUntil ? (showUntil - Date.now()) : 6000;
    if (calculatedRemaining <= 300) {
        dismissToast(false);
        return;
    }

    if (clickDismissTimer) {
        clearTimeout(clickDismissTimer);
        clickDismissTimer = null;
    }

    // Clean up any lingering Thanos dust canvases and cancel stale Thanos dissolve callbacks
    snapGen++;
    document.querySelectorAll('.dust-canvas').forEach(c => c.remove());

    const displaySender = sender && sender.length > 25 ? sender.substring(0, 23) + '…' : (sender || 'OTP Sync');
    const lbl = labels || {};
    const toastTitle = isDuplicate ? (lbl.toastTitle || '✓ Same OTP Re-sent') : (lbl.toastTitle || '✓ OTP Copied');
    const fromPrefix = lbl.toastFrom || 'from';
    const recopiedSuffix = recopiedChannel && lbl.toastRecopiedFrom
        ? lbl.toastRecopiedFrom
        : (lbl.toastRecopied || 'Re-copied to Clipboard');
    const copiedBangText = lbl.toastCopiedBang || '✓ Copied to Clipboard!';
    const delayNote = lbl.delayNote || '';
    const channelSuffix = channels ? ` · ${channels}` : '';
    const toastSender = isDuplicate
        ? `${fromPrefix} ${displaySender} · ${recopiedSuffix}`
        : `${fromPrefix} ${displaySender}${channelSuffix}`;

    let toast = document.getElementById('otpsync-toast');
    if (toast) {
        if (isDismissing || toast.style.visibility === 'hidden') {
            if (currentToastTimer) clearTimeout(currentToastTimer);
            currentToastTimer = null;
            toast.remove();
            toast = null;
            isDismissing = false;
        } else if (currentToastOtp === otp && !isDuplicate && (channels || toast.dataset.showUntil === String(showUntil))) {
            // Update burst channels & extended timeout cleanly in-place without flashing/re-sliding
            const senderNode = toast.querySelector('.mailsync-toast-sender');
            if (senderNode && toastSender) senderNode.textContent = toastSender;
            const existingDelayNode = toast.querySelector('.mailsync-toast-delay');
            if (delayNote) {
                if (existingDelayNode) {
                    existingDelayNode.textContent = delayNote;
                } else {
                    const cb = toast.querySelector('.mailsync-toast-content');
                    if (cb) {
                        const dn = document.createElement('div');
                        dn.className = 'mailsync-toast-delay';
                        dn.textContent = delayNote;
                        cb.appendChild(dn);
                    }
                }
            } else if (existingDelayNode) {
                existingDelayNode.remove();
            }
            if (showUntil && showUntil > Date.now()) {
                toast.dataset.showUntil = String(showUntil);
                if (currentToastTimer) clearTimeout(currentToastTimer);
                currentToastTimer = setTimeout(() => { dismissToast(true); }, Math.max(500, showUntil - Date.now()));
            }
            return;
        } else if (shouldSlideIn && (toast.classList.contains('show') || toast.dataset.slidingIn === '1')) {
            // Smoothly slide old toast out before sliding the fresh / re-sent toast in from right-to-left
            if (currentToastTimer) clearTimeout(currentToastTimer);
            currentToastTimer = null;
            if (transitionSwapTimer) clearTimeout(transitionSwapTimer);
            toast.classList.remove('show');
            toast.classList.add('hide');
            const oldToast = toast;
            transitionSwapTimer = setTimeout(() => {
                transitionSwapTimer = null;
                if (oldToast.parentNode) oldToast.remove();
                renderPinnedToast(otp, sender, showUntil, isDuplicate, true, channels, labels, recopiedChannel);
            }, 280);
            return;
        } else {
            // Replace non-visible or in-flight swap toast cleanly and cancel any pending swap timer
            if (transitionSwapTimer) {
                clearTimeout(transitionSwapTimer);
                transitionSwapTimer = null;
            }
            if (currentToastTimer) clearTimeout(currentToastTimer);
            currentToastTimer = null;
            toast.remove();
            toast = null;
        }
    }

    isDismissing = false;

    toast = document.createElement('div');
    toast.id = 'otpsync-toast';
    currentToastOtp = otp;
    toast.dataset.fromLabel = fromPrefix;
    if (isDuplicate) toast.dataset.duplicate = 'true';
    toast.dataset.showUntil = showUntil.toString();

    const iconBox = document.createElement('div');
    iconBox.className = 'mailsync-toast-icon';
    const iconImgEl = document.createElement('img');
    iconImgEl.src = chrome.runtime.getURL('icon48.png');
    iconImgEl.width = 24;
    iconImgEl.height = 24;
    iconImgEl.alt = 'OTP Sync';
    iconBox.appendChild(iconImgEl);

    const contentBox = document.createElement('div');
    contentBox.className = 'mailsync-toast-content';

    const titleNode = document.createElement('div');
    titleNode.className = 'mailsync-toast-title';
    titleNode.textContent = toastTitle;

    const codeNode = document.createElement('div');
    codeNode.className = 'mailsync-toast-code';
    codeNode.textContent = otp;

    const senderNode = document.createElement('div');
    senderNode.className = 'mailsync-toast-sender';
    senderNode.textContent = toastSender;

    contentBox.appendChild(titleNode);
    contentBox.appendChild(codeNode);
    contentBox.appendChild(senderNode);
    if (delayNote) {
        const delayNode = document.createElement('div');
        delayNode.className = 'mailsync-toast-delay';
        delayNode.textContent = delayNote;
        contentBox.appendChild(delayNode);
    }
    toast.appendChild(iconBox);
    toast.appendChild(contentBox);

    const mount = () => {
        const container = document.body || document.documentElement;
        if (container) {
            container.appendChild(toast);
        } else {
            document.addEventListener('DOMContentLoaded', () => {
                (document.body || document.documentElement).appendChild(toast);
            }, { once: true });
        }
    };
    mount();

    toast.addEventListener('click', () => {
        suppressStorageDismissUntil = Date.now() + 2500;
        const legacyCopy = () => {
            try {
                const prevFocus = document.activeElement;
                const textArea = document.createElement("textarea");
                textArea.value = otp;
                textArea.style.position = "fixed";
                textArea.style.opacity = "0";
                document.body.appendChild(textArea);
                textArea.focus();
                textArea.select();
                document.execCommand('copy');
                document.body.removeChild(textArea);
                if (prevFocus && typeof prevFocus.focus === 'function') prevFocus.focus();
            } catch (_) {}
        };
        if (navigator.clipboard && navigator.clipboard.writeText) {
            navigator.clipboard.writeText(otp).catch(legacyCopy);
        } else {
            legacyCopy();
        }
        const titleEl = toast.querySelector('.mailsync-toast-title');
        if (titleEl) titleEl.textContent = copiedBangText;
        chrome.storage.local.remove('pendingToast').catch(() => {});
        if (clickDismissTimer) clearTimeout(clickDismissTimer);
        clickDismissTimer = setTimeout(() => {
            clickDismissTimer = null;
            dismissToast(true);
        }, 350);
    });

    if (shouldSlideIn) {
        toast.dataset.slidingIn = '1';
        toast.addEventListener('transitionend', () => {
            if (toast) delete toast.dataset.slidingIn;
        }, { once: true });
        // Force initial off-screen translateX/opacity layout commit so CSS transition always slides smoothly right-to-left
        void toast.offsetWidth;
        requestAnimationFrame(() => {
            if (toast && toast.parentNode) {
                toast.classList.add('show');
            }
        });
    } else {
        // Pinned sticky feel: instant presence with zero jitter across tab switches!
        toast.style.transition = 'none';
        toast.classList.add('show');
        void toast.offsetWidth;
        requestAnimationFrame(() => {
            if (toast) toast.style.transition = '';
        });
    }

    if (currentToastTimer) clearTimeout(currentToastTimer);
    currentToastTimer = setTimeout(() => {
        dismissToast(true);
    }, calculatedRemaining);
}

function snapThanos(element) {
    if (!element || !element.parentNode) {
        isDismissing = false;
        return;
    }
    const LAYER_COUNT = 32;
    const rect = element.getBoundingClientRect();
    if (rect.width === 0 || rect.height === 0) {
        if (element.parentNode) element.remove();
        isDismissing = false;
        return;
    }

    // Native Canvas Recreation of the Toast
    // 100% CSP compliance and zero external dependencies
    const canvas = document.createElement('canvas');
    const scale = window.devicePixelRatio || 1;
    const cw = Math.floor(rect.width * scale);
    const ch = Math.floor(rect.height * scale);
    canvas.width = cw;
    canvas.height = ch;
    const ctx = canvas.getContext('2d');
    if (!ctx) {
        if (element.parentNode) element.remove();
        isDismissing = false;
        return;
    }
    ctx.scale(scale, scale);

    // Draw Background
    ctx.fillStyle = '#16161c';
    ctx.beginPath();
    if (ctx.roundRect) {
        ctx.roundRect(0, 0, rect.width, rect.height, 16);
    } else {
        ctx.rect(0, 0, rect.width, rect.height);
    }
    ctx.fill();

    // Draw Border
    ctx.strokeStyle = 'rgba(0, 255, 163, 0.3)';
    ctx.lineWidth = 1;
    ctx.stroke();

    // Draw Icon Box
    ctx.fillStyle = 'rgba(0,255,163,0.12)';
    ctx.beginPath();
    if (ctx.roundRect) {
        ctx.roundRect(16, 14, 40, 40, 10);
    } else {
        ctx.rect(16, 14, 40, 40);
    }
    ctx.fill();
    ctx.strokeStyle = 'rgba(0,255,163,0.2)';
    ctx.stroke();

    // Draw Icon Image
    const iconImg = element.querySelector('.mailsync-toast-icon img');
    if (iconImg && iconImg.complete && iconImg.naturalWidth > 0) {
        try {
            ctx.drawImage(iconImg, 16 + 8, 14 + 8, 24, 24);
        } catch (_) {}
    }

    // Draw Texts using textContent and reset letterSpacing before sender line
    const titleEl = element.querySelector('.mailsync-toast-title');
    const titleText = titleEl ? (titleEl.textContent || '✓ OTP Copied') : '✓ OTP Copied';
    ctx.fillStyle = '#00FFA3';
    ctx.font = '700 11px -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, sans-serif';
    if (ctx.letterSpacing !== undefined) ctx.letterSpacing = '0px';
    ctx.fillText(titleText, 70, 26, Math.max(80, rect.width - 86));

    const codeEl = element.querySelector('.mailsync-toast-code');
    const otpText = codeEl ? (codeEl.textContent || '') : '';
    ctx.fillStyle = '#FFFFFF';
    ctx.font = '800 22px -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, sans-serif';
    if (ctx.letterSpacing !== undefined) ctx.letterSpacing = '3px';
    ctx.fillText(otpText, 70, 50, Math.max(80, rect.width - 86));

    const senderEl = element.querySelector('.mailsync-toast-sender');
    const senderText = senderEl ? (senderEl.textContent || '') : '';
    ctx.fillStyle = '#9CA3AF';
    ctx.font = '400 11px -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, sans-serif';
    if (ctx.letterSpacing !== undefined) ctx.letterSpacing = '0px';
    const maxLineW = Math.max(100, rect.width - 86);
    const words = senderText.split(' ');
    let curLine = '';
    let lineY = 67;
    for (let w = 0; w < words.length; w++) {
        const testLine = curLine ? `${curLine} ${words[w]}` : words[w];
        if (ctx.measureText(testLine).width > maxLineW && curLine) {
            ctx.fillText(curLine, 70, lineY, maxLineW);
            curLine = words[w];
            lineY += 15;
            if (lineY > rect.height - 6) break;
        } else {
            curLine = testLine;
        }
    }
    if (curLine && lineY <= rect.height - 4) {
        ctx.fillText(curLine, 70, lineY, maxLineW);
    }

    let originalData;
    try {
        originalData = ctx.getImageData(0, 0, cw, ch);
    } catch (e) {
        if (element.parentNode) element.remove();
        isDismissing = false;
        return;
    }

    const canvases = [];
    const imageDataList = [];

    for (let i = 0; i < LAYER_COUNT; i++) {
        const c = document.createElement('canvas');
        c.width = cw;
        c.height = ch;
        c.className = 'dust-canvas';
        c.style.width = rect.width + 'px';
        c.style.height = rect.height + 'px';
        c.style.top = rect.top + 'px';
        c.style.left = rect.left + 'px';
        (document.body || document.documentElement).appendChild(c);
        canvases.push(c);

        const layerCtx = c.getContext('2d');
        imageDataList.push(layerCtx.createImageData(cw, ch));
    }

    // Distribute pixels across 32 layers
    for (let x = 0; x < cw; x++) {
        for (let y = 0; y < ch; y++) {
            const pixelIndex = (y * cw + x) * 4;
            if (originalData.data[pixelIndex + 3] > 0) {
                const layerIndex = Math.floor((LAYER_COUNT * (Math.random() + 2 * x / cw)) / 3);
                const safeLayer = Math.min(LAYER_COUNT - 1, Math.max(0, layerIndex));

                imageDataList[safeLayer].data[pixelIndex] = originalData.data[pixelIndex];
                imageDataList[safeLayer].data[pixelIndex + 1] = originalData.data[pixelIndex + 1];
                imageDataList[safeLayer].data[pixelIndex + 2] = originalData.data[pixelIndex + 2];
                imageDataList[safeLayer].data[pixelIndex + 3] = originalData.data[pixelIndex + 3];
            }
        }
    }

    for (let i = 0; i < LAYER_COUNT; i++) {
        canvases[i].getContext('2d').putImageData(imageDataList[i], 0, 0);
    }

    // Hide original element immediately
    element.style.visibility = 'hidden';

    const mySnapGen = snapGen;
    canvases.forEach((c, i) => {
        setTimeout(() => {
            if (mySnapGen !== snapGen) {
                if (c.parentNode) c.remove();
                return;
            }
            const randomAngle = (Math.random() * 60 - 30) * Math.PI / 180;
            const randomDistance = 150 + Math.random() * 150;
            const tx = Math.cos(randomAngle) * randomDistance;
            const ty = Math.sin(randomAngle) * randomDistance - 50;
            const rotate = (Math.random() - 0.5) * 45;

            c.style.transform = `translate(${tx}px, ${ty}px) rotate(${rotate}deg)`;
            c.style.opacity = '0';
            c.style.filter = 'blur(2px)';

            setTimeout(() => {
                if (c.parentNode) c.remove();
                if (i === LAYER_COUNT - 1) {
                    if (element.parentNode) element.remove();
                    if (mySnapGen === snapGen) {
                        isDismissing = false;
                    }
                }
            }, 1500);
        }, i * 35);
    });
}

    // ─── Ultra-Advanced Universal Shadow-DOM & Full-Frame Auth/OTP Engine ────────
    let hasSignaledLogin = false;
    let lastLoginHeartbeat = 0;
    let lastVisibleOtpPulse = 0;
    let lastOtpIntentSent = 0;
    let detectionTimeout = null;

    function safeSendMessage(msg) {
        try {
            chrome.runtime.sendMessage(msg).catch((e) => {
                if (e && e.message && (
                    e.message.includes("Extension context invalidated") ||
                    e.message.includes("No SW") ||
                    e.message.includes("Receiving end does not exist") ||
                    e.message.includes("Could not establish connection")
                )) return;
            });
        } catch (_) {}
    }

    function sendOtpIntent(source, force = false) {
        if (document.hidden) return;
        const now = Date.now();
        if (!force && now - lastOtpIntentSent < 4000) return;
        lastOtpIntentSent = now;
        safeSendMessage({
            action: "otp_intent",
            host: window.location.hostname,
            title: document.title || '',
            source: source
        });
    }

    // Recursively query selectors piercing open Shadow DOMs
    function querySelectorAllDeep(selector, root = document, results = [], depth = 0) {
        if (!root || depth > 5 || results.length > 80) return results;
        try {
            const matched = root.querySelectorAll(selector);
            for (let i = 0; i < matched.length && results.length < 80; i++) {
                results.push(matched[i]);
            }
            const all = root.querySelectorAll('*');
            for (let i = 0; i < Math.min(all.length, 1500); i++) {
                if (all[i].shadowRoot) {
                    querySelectorAllDeep(selector, all[i].shadowRoot, results, depth + 1);
                }
            }
        } catch (_) {}
        return results;
    }

    function isElementVisible(el) {
        if (!el) return false;
        try {
            const style = window.getComputedStyle(el);
            if (style.display === 'none' || style.visibility === 'hidden' || style.opacity === '0') return false;
            const rect = el.getBoundingClientRect();
            return rect.width > 0 && rect.height > 0;
        } catch (_) {
            return true;
        }
    }

    function getInputLabelText(el) {
        try {
            const rootNode = typeof el.getRootNode === 'function' ? el.getRootNode() : document;
            const queryRoot = (rootNode && typeof rootNode.querySelector === 'function') ? rootNode : document;
            const labelledBy = (el.getAttribute('aria-labelledby') || '').trim();
            if (labelledBy) {
                const labelText = labelledBy.split(/\s+/).map(id => {
                    const node = (typeof queryRoot.getElementById === 'function' ? queryRoot.getElementById(id) : queryRoot.querySelector(`#${CSS.escape(id)}`))
                        || document.getElementById(id);
                    return node ? (node.textContent || '') : '';
                }).join(' ').trim();
                if (labelText) return labelText;
            }
            if (el.id) {
                const lbl = queryRoot.querySelector(`label[for="${CSS.escape(el.id)}"]`)
                    || document.querySelector(`label[for="${CSS.escape(el.id)}"]`);
                if (lbl && lbl.textContent) return lbl.textContent;
            }
            const closestLabel = el.closest('label');
            if (closestLabel && closestLabel.textContent) return closestLabel.textContent;
        } catch (_) {}
        return '';
    }

    function isExplicitOtpInput(el) {
        if (!el || el.tagName !== 'INPUT') return false;
        const type = (el.type || 'text').toLowerCase();
        if (type !== 'text' && type !== 'tel' && type !== 'number' && type !== 'password') return false;

        const autocompleteTokens = (el.getAttribute('autocomplete') || '').toLowerCase().trim().split(/\s+/);
        if (autocompleteTokens.includes('one-time-code')) return true;

        const id = (el.id || '').toLowerCase();
        const name = (el.name || '').toLowerCase();
        const placeholder = (el.placeholder || '').toLowerCase();
        const aria = (el.getAttribute('aria-label') || '').toLowerCase();
        const testId = (el.getAttribute('data-testid') || el.getAttribute('data-test') || '').toLowerCase();
        const labelTxt = getInputLabelText(el).toLowerCase();
        const combined = `${id} ${name} ${placeholder} ${aria} ${testId} ${labelTxt}`;

        if (/\b(otp|one[_ -]?time|passcode|verification[_ -]?code|security[_ -]?code|auth[_ -]?code|pin[_ -]?code|2fa|mfa|two[_ -]?factor|sms[_ -]?code|email[_ -]?code|enter[_ -]?code|tpin|mpin)\b/i.test(combined)) {
            return true;
        }

        // Segmented OTP boxes (4-8 single char inputs with numeric/tel/text hints)
        if (el.maxLength === 1 && (el.pattern === '[0-9]*' || type === 'tel' || type === 'number' || el.inputMode === 'numeric' || /digit|otp|code|pin/i.test(combined))) {
            return true;
        }

        return false;
    }

    function isPhoneOrEmailInput(el) {
        if (!el || el.tagName !== 'INPUT') return false;
        const type = (el.type || 'text').toLowerCase();
        if (type === 'tel' || type === 'email' || type === 'password') return true;
        const autocompleteTokens = (el.getAttribute('autocomplete') || '').toLowerCase().trim().split(/\s+/);
        if (autocompleteTokens.some(t => t === 'tel' || t === 'email' || t === 'username' || t === 'current-password')) return true;
        const meta = `${el.id || ''} ${el.name || ''} ${el.placeholder || ''} ${el.getAttribute('aria-label') || ''}`.toLowerCase();
        return /\b(phone|mobile|cell|email|user(name)?|login|account|pan|aadhaar|card)\b/i.test(meta);
    }

    function hasVisibleOtpPrompt() {
        try {
            // Check visible explicit OTP inputs first
            const inputs = querySelectorAllDeep('input:not([type="hidden"]):not([disabled])');
            let segmentedCount = 0;
            for (let i = 0; i < inputs.length; i++) {
                const inp = inputs[i];
                if (!isElementVisible(inp)) continue;
                if (inp.maxLength === 1 || inp.maxLength === 2) segmentedCount++;
                if (isExplicitOtpInput(inp)) return true;
            }
            if (segmentedCount >= 3 && segmentedCount <= 8) return true;

            // Check active prompt headings/dialogs/forms for live OTP verification UI cues
            const promptNodes = querySelectorAllDeep('h1, h2, h3, h4, [role="heading"], label, p, [role="dialog"] span, form span, button, [class*="title" i], [class*="otp" i], [class*="verify" i]');
            for (let i = 0; i < Math.min(promptNodes.length, 60); i++) {
                const node = promptNodes[i];
                if (!isElementVisible(node)) continue;
                const txt = (node.textContent || '').trim();
                if (txt.length < 4 || txt.length > 180) continue;
                if (/(enter\s+(the\s+)?(\d[- ]?digit\s+)?(otp|code|passcode|pin|verification)|verification\s+code\s+(has\s+been\s+)?sent|otp\s+(has\s+been\s+)?sent\s+to|resend\s+(otp|code)\s+in|didn'?t\s+receive\s+(the\s+)?(otp|code)|2[- ]step\s+verification|two[- ]factor|check\s+your\s+(sms|messages|phone|email)\s+for\s+(a\s+|the\s+)?code)/i.test(txt)) {
                    return true;
                }
            }
        } catch (_) {}
        return false;
    }

    function isAuthOrLoginPage() {
        try {
            const pathname = (window.location.pathname || '').toLowerCase();
            const search = (window.location.search || '').toLowerCase();
            const fullUrl = pathname + search;
            const isAuthUrl = /(^|\/|\?|&|=|_|-)(login|signin|sign-in|log-in|auth|oauth|sso|verify|verification|otp|2fa|mfa|two-factor|passcode|checkout|payment|pay|acs|3ds|challenge|register|signup)($|\/|\?|&|=|_|-)/i.test(fullUrl);

            if (hasVisibleOtpPrompt()) return true;

            // Explicit Password, Tel, or Segmented Inputs
            const authInputs = querySelectorAllDeep('input:not([type="hidden"]):not([disabled])');
            for (let i = 0; i < Math.min(authInputs.length, 30); i++) {
                const inp = authInputs[i];
                if (!isElementVisible(inp)) continue;
                const t = (inp.type || 'text').toLowerCase();
                if (t === 'password' || t === 'tel') return true;
                if (isAuthUrl && isPhoneOrEmailInput(inp)) return true;
            }

            if (isAuthUrl) {
                const authButtons = querySelectorAllDeep('button, input[type="submit"], input[type="button"], [role="button"]');
                for (let i = 0; i < Math.min(authButtons.length, 20); i++) {
                    const text = (authButtons[i].textContent || authButtons[i].value || '').toLowerCase().trim();
                    if (/(sign\s*in|log\s*in|send\s*otp|get\s*otp|request\s*otp|resend|verify|continue|next|proceed|pay|submit|authenticate)/i.test(text)) {
                        return true;
                    }
                }
            }
        } catch (_) {}
        return false;
    }

    function detectLoginPage(forceRefresh = false) {
        if (document.hidden) return;
        const now = Date.now();
        const otpScreenVisible = hasVisibleOtpPrompt();
        const isLogin = otpScreenVisible || isAuthOrLoginPage();

        if (otpScreenVisible && (forceRefresh || now - lastVisibleOtpPulse > 15000)) {
            lastVisibleOtpPulse = now;
            sendOtpIntent('visible_otp_screen', forceRefresh);
        }

        if (isLogin) {
            if (!hasSignaledLogin || forceRefresh || now - lastLoginHeartbeat > 20000) {
                hasSignaledLogin = true;
                lastLoginHeartbeat = now;
                safeSendMessage({
                    action: "pc_login_detected",
                    url: window.location.hostname,
                    title: document.title || ''
                });
            }
        } else if (hasSignaledLogin) {
            hasSignaledLogin = false;
            safeSendMessage({ action: "pc_login_cleared" });
        }
    }

    function scheduleAuthAndOtpScan(delayMs = 250) {
        if (detectionTimeout) clearTimeout(detectionTimeout);
        detectionTimeout = setTimeout(() => detectLoginPage(false), delayMs);
    }

    // ─── True OTP & Auth Step-1 Button Detection ──────────────────────────────────
    function isExplicitOtpButton(el) {
        if (!el) return false;
        const btnText = (el.textContent || el.value || el.getAttribute('aria-label') || '').toLowerCase().trim();
        const hasOtpText = /\b(otp|one[- ]?time|passcode|verification\s*code|security\s*code|auth\s*code|sms\s*code|email\s*code)\b/i.test(btnText) ||
                           /\b(resend|send|request|get|generate|verify|confirm)\s*(the\s*)?(otp|code|pin|sms)\b/i.test(btnText) ||
                           /^(send otp|get otp|request otp|resend otp|verify otp|submit otp|send code|get code|resend code|verify)$/i.test(btnText);
        const meta = `${el.id || ''} ${typeof el.className === 'string' ? el.className : ''} ${el.getAttribute('data-testid') || ''}`.toLowerCase();
        const hasOtpIdOrClass = /(otp|resend[_-]?code|send[_-]?otp|get[_-]?otp|verify[_-]?code|2fa|mfa)/i.test(meta);
        return hasOtpText || hasOtpIdOrClass;
    }

    function isAuthStepButton(el) {
        if (!el) return false;
        const btnText = (el.textContent || el.value || el.getAttribute('aria-label') || '').toLowerCase().trim();
        if (btnText.length === 0 || btnText.length > 60) return false;
        return /^(continue|next|proceed|submit|log\s*in|sign\s*in|sign\s*up|get\s*started|verify|confirm|authenticate|pay|pay\s*now|send)$/i.test(btnText) ||
               /(continue|log\s*in|sign\s*in|proceed\s*to\s*pay|verify\s*account)/i.test(btnText);
    }

    function formContainsAuthInput(container) {
        if (!container) return false;
        const inputs = querySelectorAllDeep('input:not([type="hidden"]):not([disabled])', container);
        for (let i = 0; i < inputs.length; i++) {
            if (isExplicitOtpInput(inputs[i]) || isPhoneOrEmailInput(inputs[i])) return true;
        }
        return false;
    }

    // ─── Active User Activity & Multi-Signal OTP Intent Reporting ─────────────────
    let lastActivityReport = 0;
    function reportUserActivity(force = false) {
        if (document.hidden) return;
        const now = Date.now();
        if (force || now - lastActivityReport > 10000) {
            lastActivityReport = now;
            safeSendMessage({ action: "user_activity" });
        }
    }

    window.addEventListener('keydown', (e) => {
        reportUserActivity();
        if (e.key === 'Enter' && e.target && e.target.tagName === 'INPUT') {
            const target = e.target;
            if (isExplicitOtpInput(target) || isPhoneOrEmailInput(target) || isAuthOrLoginPage()) {
                sendOtpIntent('enter_key_submit', true);
            }
        }
    }, { capture: true, passive: true });

    window.addEventListener('pointerdown', () => reportUserActivity(), { capture: true, passive: true });
    window.addEventListener('mousemove', () => reportUserActivity(), { passive: true });
    document.addEventListener('scroll', () => reportUserActivity(), { capture: true, passive: true });

    // Capture phase ensures even framework event.stopPropagation() buttons are caught!
    document.addEventListener('click', (e) => {
        reportUserActivity(true);
        const path = typeof e.composedPath === 'function' ? e.composedPath() : [e.target];
        for (let i = 0; i < Math.min(path.length, 6); i++) {
            const node = path[i];
            if (!node || node.nodeType !== 1) continue;
            const tag = node.tagName;
            const role = node.getAttribute && node.getAttribute('role');
            const isClickable = tag === 'BUTTON' || tag === 'A' || role === 'button' ||
                                (tag === 'INPUT' && (node.type === 'submit' || node.type === 'button'));
            if (!isClickable) continue;

            if (isExplicitOtpButton(node)) {
                sendOtpIntent('explicit_otp_button_click', true);
                return;
            }
            if (isAuthStepButton(node)) {
                const parentForm = node.closest('form') || node.closest('[role="dialog"]');
                if (isAuthOrLoginPage() || (parentForm && formContainsAuthInput(parentForm))) {
                    sendOtpIntent('auth_step_button_click', true);
                    return;
                }
            }
        }
    }, { capture: true, passive: true });

    // Catch native form submits in auth/login flows
    document.addEventListener('submit', (e) => {
        reportUserActivity(true);
        if (formContainsAuthInput(e.target) || isAuthOrLoginPage()) {
            sendOtpIntent('auth_form_submit', true);
        }
    }, { capture: true, passive: true });

    // Focusing or typing in an OTP box immediately pulses intent
    document.addEventListener('focusin', (e) => {
        reportUserActivity();
        const path = typeof e.composedPath === 'function' ? e.composedPath() : [e.target];
        const target = path[0] || e.target;
        if (target && isExplicitOtpInput(target)) {
            sendOtpIntent('otp_input_focus', true);
        }
    }, { capture: true, passive: true });

    document.addEventListener('input', (e) => {
        reportUserActivity();
        const path = typeof e.composedPath === 'function' ? e.composedPath() : [e.target];
        const target = path[0] || e.target;
        if (target && isExplicitOtpInput(target)) {
            sendOtpIntent('otp_input_typing', false);
        } else if (target && isPhoneOrEmailInput(target) && isAuthOrLoginPage()) {
            detectLoginPage(false);
        }
    }, { capture: true, passive: true });

    // SPA routing changes (React / Vue / Angular / Next.js)
    window.addEventListener('popstate', () => scheduleAuthAndOtpScan(150), { passive: true });
    window.addEventListener('hashchange', () => scheduleAuthAndOtpScan(150), { passive: true });

    const heartbeatTimer = setInterval(() => {
        if (!isExtContextAlive()) {
            clearInterval(heartbeatTimer);
            return;
        }
        if (!document.hidden && (hasSignaledLogin || hasVisibleOtpPrompt())) {
            detectLoginPage(false);
        }
    }, 20000);

    scheduleAuthAndOtpScan(100);
    const attachDomObserver = () => {
        const targetRoot = document.body || document.documentElement;
        if (targetRoot) {
            const observer = new MutationObserver((mutations) => {
                if (!isExtContextAlive()) {
                    observer.disconnect();
                    return;
                }
                const hasRelevantMutation = mutations.some(m => {
                    const t = m.target;
                    if (!t) return false;
                    if (t.id === 'otpsync-toast' || (t.classList && t.classList.contains('dust-canvas'))) return false;
                    if (t.closest && t.closest('#otpsync-toast')) return false;
                    return true;
                });
                if (hasRelevantMutation) scheduleAuthAndOtpScan(250);
            });
            observer.observe(targetRoot, { childList: true, subtree: true, attributes: true, attributeFilter: ['type', 'class', 'style'] });
        }
    };
    if (document.body || document.documentElement) {
        attachDomObserver();
    } else {
        document.addEventListener('DOMContentLoaded', attachDomObserver, { once: true });
    }

    window.__otpsync_checkToast = checkAndDisplayPendingToast;
})();
