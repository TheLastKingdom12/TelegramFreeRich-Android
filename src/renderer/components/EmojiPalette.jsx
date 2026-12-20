/**
 * EmojiPalette — Telegram Premium custom emoji picker popover.
 *
 * Lets the user paste any `https://t.me/addemoji/<PackName>` link (or pack
 * name), fetches all custom emojis via Bot API `getStickerSet` through the
 * native Android bridge, caches thumbnails locally, and inserts
 * `<tg-emoji emoji-id="...">` inline into the TipTap editor.
 *
 * @module components/EmojiPalette
 */

import { useCallback, useEffect, useState } from 'react';
import { resolveEmojiThumbSrc } from '../../shared/html-serializer.js';
import { useI18n } from '../i18n/index.js';

/**
 * Single custom emoji tile with Telegram thumbnail + graceful Unicode fallback.
 * @param {{ item: { id: string, emoji: string, thumbId?: string }, onPick: (item: object) => void }} props
 */
function EmojiCell({ item, onPick }) {
  const [imgFailed, setImgFailed] = useState(false);
  const src = resolveEmojiThumbSrc(item.thumbId);

  return (
    <button
      type="button"
      className="emoji-cell"
      title={item.emoji || item.id}
      aria-label={item.emoji || item.id}
      onMouseDown={(e) => e.preventDefault()}
      onClick={() => onPick(item)}
    >
      {src && !imgFailed ? (
        <img
          src={src}
          alt={item.emoji || '⭐'}
          loading="lazy"
          draggable={false}
          onError={() => setImgFailed(true)}
        />
      ) : (
        <span>{item.emoji || '⭐'}</span>
      )}
    </button>
  );
}

/**
 * @param {{
 *   open: boolean,
 *   onPick: (item: { id: string, emoji: string, thumbId?: string }) => void,
 * }} props
 */
export default function EmojiPalette({ open, onPick }) {
  const { t } = useI18n();
  const [packs, setPacks] = useState([]);
  const [activePack, setActivePack] = useState('');
  const [packUrl, setPackUrl] = useState('');
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState('');

  const api = typeof window !== 'undefined' ? window.app?.automation : null;

  const refresh = useCallback(async () => {
    if (!api?.listEmojiPacks) return;
    try {
      const res = await api.listEmojiPacks();
      const list = Array.isArray(res?.packs) ? res.packs : [];
      setPacks(list);
      setActivePack((prev) =>
        list.some((p) => p.name === prev) ? prev : list[0]?.name || '',
      );
    } catch {
      // ignore
    }
  }, [api]);

  useEffect(() => {
    if (open) {
      setError('');
      refresh();
    }
  }, [open, refresh]);

  const handleImport = async (e) => {
    e.preventDefault();
    const raw = packUrl.trim();
    if (!raw || !api?.importEmojiPack) return;
    setLoading(true);
    setError('');
    try {
      const res = await api.importEmojiPack(raw);
      if (!res?.ok) {
        setError(res?.error || t('emoji.importFailed'));
      } else {
        setPackUrl('');
        await refresh();
        if (res.pack?.name) setActivePack(res.pack.name);
      }
    } catch (err) {
      setError(err?.message || t('emoji.importFailed'));
    } finally {
      setLoading(false);
    }
  };

  const handleDelete = async (name) => {
    if (!api?.deleteEmojiPack || !name) return;
    try {
      await api.deleteEmojiPack(name);
      await refresh();
    } catch {
      // ignore
    }
  };

  const currentPack = packs.find((p) => p.name === activePack) || packs[0] || null;

  return (
    <div className="emoji-palette">
      <form className="emoji-import" onSubmit={handleImport}>
        <input
          type="text"
          className="emoji-input"
          value={packUrl}
          onChange={(e) => setPackUrl(e.target.value)}
          placeholder={t('emoji.packPlaceholder')}
          disabled={loading || !api}
          dir="ltr"
        />
        <button
          type="submit"
          className="emoji-add-btn"
          disabled={loading || !packUrl.trim() || !api}
        >
          {loading ? t('emoji.adding') : t('emoji.add')}
        </button>
      </form>

      {error && <div className="emoji-error">{error}</div>}

      {packs.length > 0 ? (
        <>
          <div className="emoji-packs">
            {packs.map((pack) => (
              <button
                key={pack.name}
                type="button"
                className={`emoji-pack-tab${currentPack?.name === pack.name ? ' active' : ''}`}
                onClick={() => setActivePack(pack.name)}
                title={pack.title || pack.name}
              >
                <span>{pack.title || pack.name}</span>
                <span
                  role="button"
                  tabIndex={0}
                  className="emoji-pack-del"
                  title={t('emoji.deletePack')}
                  aria-label={t('emoji.deletePack')}
                  onClick={(ev) => {
                    ev.stopPropagation();
                    handleDelete(pack.name);
                  }}
                  onKeyDown={(ev) => {
                    if (ev.key === 'Enter' || ev.key === ' ') {
                      ev.preventDefault();
                      ev.stopPropagation();
                      handleDelete(pack.name);
                    }
                  }}
                >
                  ×
                </span>
              </button>
            ))}
          </div>

          <div className="emoji-grid">
            {(currentPack?.stickers || []).map((item) => (
              <EmojiCell key={item.id} item={item} onPick={onPick} />
            ))}
          </div>
        </>
      ) : (
        <div className="emoji-empty">
          {api ? t('emoji.empty') : t('auto.androidOnly')}
        </div>
      )}

      <div className="emoji-hint">{t('emoji.hint')}</div>
    </div>
  );
}
