/**
 * Android / Web fallback bridge for window.app.
 *
 * When running inside Electron, preload.js already defines window.app.
 * When running inside Android WebView, MainActivity injects window.AndroidBridge,
 * and this module wraps it in the exact async window.app contract expected by
 * App.jsx, Settings.jsx and TitleBar.jsx.
 * When opened in a standard browser, it falls back to localStorage + fetch.
 */

const STORAGE_KEY = 'tfr-web-settings';
const ALLOWED_METHODS = new Set([
  'sendRichMessage',
  'sendRichMessageDraft',
  'editMessageText',
  'sendChecklist',
  'getMe',
]);

let nextCallbackId = 1;
const pendingCallbacks = new Map();

if (typeof window !== 'undefined') {
  window.__tfrAndroidCallback = (callbackId, rawJson) => {
    const entry = pendingCallbacks.get(callbackId);
    if (!entry) return;
    pendingCallbacks.delete(callbackId);
    try {
      entry.resolve(JSON.parse(rawJson));
    } catch {
      entry.resolve({ ok: false, description: 'Invalid bridge response' });
    }
  };
}

function callAndroidAsync(action, payload) {
  return new Promise((resolve) => {
    const callbackId = String(nextCallbackId++);
    pendingCallbacks.set(callbackId, { resolve });
    try {
      window.AndroidBridge.callAsync(callbackId, action, JSON.stringify(payload || {}));
    } catch (err) {
      pendingCallbacks.delete(callbackId);
      resolve({ ok: false, description: err?.message || 'Android bridge error' });
    }
  });
}

function readWebSettings() {
  try {
    const raw = localStorage.getItem(STORAGE_KEY);
    return raw ? JSON.parse(raw) : {};
  } catch {
    return {};
  }
}

function writeWebSettings(data) {
  localStorage.setItem(STORAGE_KEY, JSON.stringify(data));
}

export function initAppBridge() {
  if (typeof window === 'undefined' || window.app) return;

  if (window.AndroidBridge) {
    window.app = {
      platform: 'android',
      win: null,
      api: (method, body) => callAndroidAsync('tg-api', { method, body }),
      saveSettings: (settings) => callAndroidAsync('save-settings', settings),
      loadSettings: () => callAndroidAsync('load-settings', {}),
      testConnection: () => callAndroidAsync('tg-test', {}),
      testProxy: () => callAndroidAsync('proxy-test', {}),
      pickMedia: (accept = 'image/*,video/*') => callAndroidAsync('pick-media', { accept }),
      automation: {
        httpStatus: () => callAndroidAsync('http-status', {}),
        httpStart: () => callAndroidAsync('http-start', {}),
        httpStop: () => callAndroidAsync('http-stop', {}),
        listDrafts: () => callAndroidAsync('drafts-list', {}),
        createDraft: (draft) => callAndroidAsync('drafts-create', draft),
        updateDraft: (draft) => callAndroidAsync('drafts-update', draft),
        deleteDraft: (id) => callAndroidAsync('drafts-delete', { id }),
        sendDraft: (payload) => callAndroidAsync('drafts-send', payload),
        listSkills: () => callAndroidAsync('skills-list', {}),
        createSkill: (skill) => callAndroidAsync('skills-create', skill),
        updateSkill: (skill) => callAndroidAsync('skills-update', skill),
        deleteSkill: (id) => callAndroidAsync('skills-delete', { id }),
        listSamples: () => callAndroidAsync('samples-list', {}),
        addSample: (text) => callAndroidAsync('samples-add', { text }),
        clearSamples: () => callAndroidAsync('samples-clear', {}),
        getHandoff: () => callAndroidAsync('handoff-get', {}),
        approveHandoff: (extra) => callAndroidAsync('handoff-approve', extra || {}),
        clearHandoff: () => callAndroidAsync('handoff-clear', {}),
        listEmojiPacks: () => callAndroidAsync('emoji-packs-list', {}),
        importEmojiPack: (url) => callAndroidAsync('emoji-packs-import', { url }),
        deleteEmojiPack: (name) => callAndroidAsync('emoji-packs-delete', { name }),
      },
    };
    return;
  }

  // Browser fallback (e.g. mobile browser / PWA preview)
  window.app = {
    platform: 'web',
    win: null,
    async api(method, body) {
      const saved = readWebSettings();
      if (!saved.token) return { ok: false, description: 'Bot token not configured' };
      if (!ALLOWED_METHODS.has(method)) return { ok: false, description: 'Invalid API method' };
      try {
        const res = await fetch(`https://api.telegram.org/bot${saved.token}/${method}`, {
          method: 'POST',
          headers: { 'Content-Type': 'application/json' },
          body: JSON.stringify(body || {}),
        });
        return await res.json();
      } catch (err) {
        return { ok: false, description: err?.message || 'Network error' };
      }
    },
    async saveSettings(settings = {}) {
      const current = readWebSettings();
      const next = {
        ...current,
        ...(settings.token !== undefined ? { token: settings.token } : {}),
        ...(settings.chatId !== undefined ? { chatId: settings.chatId } : {}),
        ...(settings.lang !== undefined ? { lang: settings.lang } : {}),
        ...(settings.businessConnectionId !== undefined
          ? { businessConnectionId: settings.businessConnectionId }
          : {}),
      };
      writeWebSettings(next);
      return { ok: true, proxy: { mode: 'system', scheme: 'socks5', host: '127.0.0.1', port: 10808, username: '', hasPassword: false } };
    },
    async loadSettings() {
      const saved = readWebSettings();
      return {
        tokenSet: !!saved.token,
        chatId: saved.chatId || '',
        lang: saved.lang || 'en',
        businessConnectionId: saved.businessConnectionId || '',
        proxy: { mode: 'system', scheme: 'socks5', host: '127.0.0.1', port: 10808, username: '', hasPassword: false },
      };
    },
    async testConnection() {
      const saved = readWebSettings();
      if (!saved.token) return { ok: false, description: 'Bot token not configured' };
      try {
        const res = await fetch(`https://api.telegram.org/bot${saved.token}/getMe`);
        return await res.json();
      } catch (err) {
        return { ok: false, description: err?.message || 'Network error' };
      }
    },
    async testProxy() {
      try {
        await fetch('https://api.telegram.org/bot0:invalid/getMe');
        return { ok: true, reachable: true, resolved: 'BROWSER', mode: 'system' };
      } catch (err) {
        return { ok: false, reachable: false, resolved: 'BROWSER', mode: 'system', description: err?.message };
      }
    },
  };
}
