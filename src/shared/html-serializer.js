/**
 * HTML serializer — turns the editor's DOM into the *Rich HTML style* that
 * `InputRichMessage.html` accepts.
 *
 * This is the wire format Bot API 10.1 actually documents for sending:
 *
 *   sendRichMessage → rich_message: { html | markdown, is_rtl?, skip_entity_detection? }
 *
 * Exactly one of `html` / `markdown` may be present, and there is no `blocks`
 * array on the sending side — `RichMessage.blocks` is what a bot *receives* back
 * inside `Message.rich_message`.
 *
 * Everything not in the documented tag list is unwrapped or dropped, so the
 * payload can never carry markup Telegram would reject.
 *
 * @module shared/html-serializer
 */

/* global DOMParser */

/** Documented limits for a single rich message. */
export const LIMITS = Object.freeze({
  CHARS: 32768,
  BLOCKS: 500,
  MEDIA: 50,
  TABLE_COLUMNS: 20,
  MAP_ZOOM_MIN: 13,
  MAP_ZOOM_MAX: 20,
  CHECKLIST_TASKS: 30,
  CHECKLIST_TASK_CHARS: 100,
});

/** Inline tags that map straight through, editor tag → API tag. */
const INLINE_MAP = {
  STRONG: 'b',
  B: 'b',
  EM: 'i',
  I: 'i',
  U: 'u',
  INS: 'u',
  S: 's',
  DEL: 's',
  STRIKE: 's',
  CODE: 'code',
  MARK: 'mark',
  SUB: 'sub',
  SUP: 'sup',
};

/** Block tags that map straight through. */
const BLOCK_MAP = {
  P: 'p',
  H1: 'h1',
  H2: 'h2',
  H3: 'h3',
  H4: 'h4',
  H5: 'h5',
  H6: 'h6',
  FOOTER: 'footer',
  UL: 'ul',
  OL: 'ol',
  LI: 'li',
};

/**
 * URL schemes allowed on links, and the stricter set allowed on media.
 * Exported because the preview parsers apply the same lists — a URL the
 * message will not carry should not appear in the preview either.
 */
export const LINK_SCHEMES = ['http:', 'https:', 'mailto:', 'tel:', 'tg:'];
export const MEDIA_SCHEMES = ['http:', 'https:'];

/** Bot API 10.2–10.5 local media reference scheme used with `InputRichMessage.media`. */
export const TG_MEDIA_RE = /^tg:\/\/(photo|video|audio|document)\?id=([A-Za-z0-9_-]{1,64})$/;

/**
 * Keep a media URL when it is either http(s) or a Bot API 10.2+ `tg://<kind>?id=<id>` ref.
 * @param {string} raw
 * @returns {string}
 */
export function safeMediaUrl(raw) {
  const url = String(raw || '').trim();
  if (!url) return '';
  if (TG_MEDIA_RE.test(url)) return url;
  return safeUrl(url, MEDIA_SCHEMES);
}

/**
 * Convert a Bot API 10.2+ `tg://<kind>?id=<id>` reference into a local preview URL
 * served by the Android WebView asset handler.
 * @param {string} url
 * @returns {string}
 */
export function resolveMediaPreviewSrc(url) {
  const m = String(url || '').match(TG_MEDIA_RE);
  if (!m) return url;
  return `https://appassets.androidplatform.net/__local_media/${m[2]}`;
}

/**
 * Convert a Telegram custom emoji thumbnail `file_id` into a local preview URL
 * served by the Android WebView asset handler (cached on disk, bot token never exposed).
 * @param {string} thumbId
 * @returns {string}
 */
export function resolveEmojiThumbSrc(thumbId) {
  const id = String(thumbId || '').trim();
  if (!id) return '';
  return `https://appassets.androidplatform.net/__emoji_thumb/${encodeURIComponent(id)}`;
}

/**
 * Extract unique Bot API 10.2+ `InputRichMessageMedia` entries referenced in Rich HTML.
 * @param {string} html
 * @returns {Array<{ id: string, media: { type: string, media: string } }>}
 */
export function extractAttachedMedia(html) {
  const str = String(html || '');
  const re = /tg:\/\/(photo|video|audio|document)\?id=([A-Za-z0-9_-]{1,64})/g;
  const seen = new Set();
  const list = [];
  let match;
  while ((match = re.exec(str)) !== null) {
    const [, kind, id] = match;
    if (seen.has(id)) continue;
    seen.add(id);
    list.push({
      id,
      media: {
        type: kind,
        media: `attach://${id}`,
      },
    });
  }
  return list;
}

const RTL_STRONG_RE = /[\u0590-\u08FF\u200F\uFB1D-\uFDFF\uFE70-\uFEFF]/;
const LTR_STRONG_RE = /[A-Za-z\u00C0-\u024F\u0370-\u052F\u200E]/;

/**
 * Detect natural reading direction ('ltr' | 'rtl' | null) from the first strong
 * directional character, ignoring emojis, `@`, symbols, digits, and spaces.
 * @param {string} text
 * @returns {'ltr'|'rtl'|null}
 */
export function detectBlockDir(text) {
  const str = String(text || '');
  for (const ch of str) {
    if (RTL_STRONG_RE.test(ch)) return 'rtl';
    if (LTR_STRONG_RE.test(ch)) return 'ltr';
  }
  return null;
}

/**
 * Escape text for HTML output.
 * @param {string} text
 * @returns {string}
 */
export function escapeText(text) {
  return String(text)
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;');
}

/**
 * Escape a value for use inside a double-quoted attribute.
 * @param {string} value
 * @returns {string}
 */
function escapeAttr(value) {
  return escapeText(value).replace(/"/g, '&quot;');
}

/**
 * Keep a URL only when its scheme is allowed.
 * @param {string} raw
 * @param {string[]} schemes
 * @returns {string} The URL, or '' when it is not acceptable.
 */
export function safeUrl(raw, schemes = LINK_SCHEMES) {
  const url = String(raw || '').trim();
  if (!url) return '';
  // In-document anchors are addresses, not schemes.
  if (schemes === LINK_SCHEMES && url.startsWith('#')) return url;
  const scheme = (url.match(/^([a-zA-Z][\w+.-]*:)/) || [])[1];
  if (!scheme) return '';
  return schemes.includes(scheme.toLowerCase()) ? url : '';
}

/**
 * Serialize the editor's HTML into Telegram's Rich HTML.
 *
 * Task lists have two destinations, and `inlineChecklist` picks between them:
 *
 *  - **on** (the normal case) — the task list is written into the message body
 *    as Rich HTML's own `<li><input type="checkbox">` list. Works in any chat,
 *    channels included, and keeps the checked state.
 *  - **off** — the items are lifted out of the body and returned separately for
 *    `sendChecklist`, Telegram's *interactive* checklist. That method only works
 *    for a bot acting for a connected business account in a private chat.
 *
 * Either way the items are reported, so the caller knows what it is sending.
 *
 * @param {string} editorHtml - `editor.getHTML()` output.
 * @param {object} [options]
 * @param {(html: string) => Document} [options.parse] - Injected for tests.
 * @param {boolean} [options.inlineChecklist] - Render task lists into the body.
 * @returns {{
 *   html: string,
 *   checklist: Array<{ text: string, done: boolean }>,
 *   inlinedChecklist: boolean,
 *   blocks: number,
 *   media: number,
 *   chars: number,
 * }}
 */
export function serializeEditorHtml(editorHtml, options = {}) {
  const parse =
    options.parse || ((html) => new DOMParser().parseFromString(html, 'text/html'));
  const doc = parse(`<div id="tfr-root">${editorHtml || ''}</div>`);
  const root = doc.getElementById
    ? doc.getElementById('tfr-root')
    : doc.body && doc.body.firstChild;

  const state = {
    blocks: 0,
    media: 0,
    checklist: [],
    inlineChecklist: !!options.inlineChecklist,
    isRtl: !!options.isRtl,
    nested: 0,
  };
  const html = root ? childrenToHtml(root, state) : '';
  const text = root ? root.textContent || '' : '';

  return {
    html: html.trim(),
    checklist: state.checklist,
    inlinedChecklist: state.inlineChecklist && state.checklist.length > 0,
    blocks: state.blocks,
    media: state.media,
    chars: text.length,
  };
}

/**
 * @param {Element} parent
 * @param {object} state
 * @param {boolean} [inlineOnly] - Table cells accept inline formatting only.
 * @returns {string}
 */
function childrenToHtml(parent, state, inlineOnly = false) {
  let out = '';
  let ltrBuffer = [];

  const flushLtr = () => {
    if (ltrBuffer.length === 0) return;
    state.blocks += 1;
    const rows = ltrBuffer.map((line) => `<tr><td align="left">${line}</td></tr>`).join('');
    out += `<table>${rows}</table>`;
    ltrBuffer = [];
  };

  for (const node of parent.childNodes) {
    // Merge consecutive top-level LTR paragraphs inside an RTL message into a
    // single borderless left-aligned cell so there is no extra vertical gap.
    if (
      !inlineOnly &&
      state.isRtl &&
      state.nested === 0 &&
      node.nodeType === 1 &&
      /** @type {Element} */ (node).tagName === 'P' &&
      detectBlockDir(node.textContent || '') === 'ltr'
    ) {
      const inner = childrenToHtml(/** @type {Element} */ (node), state, true);
      if (inner.trim()) {
        const ltrInner = `${inner.startsWith('\u200E') ? '' : '\u200E'}${inner}${inner.endsWith('\u200E') ? '' : '\u200E'}`;
        ltrBuffer.push(ltrInner);
      }
      continue;
    }

    // Ignore pure whitespace text nodes between consecutive LTR paragraphs
    if (ltrBuffer.length > 0 && node.nodeType === 3 && !(node.nodeValue || '').trim()) {
      continue;
    }

    flushLtr();
    out += nodeToHtml(node, state, inlineOnly);
  }

  flushLtr();
  return out;
}

/**
 * @param {Node} node
 * @param {object} state
 * @param {boolean} inlineOnly
 * @returns {string}
 */
function nodeToHtml(node, state, inlineOnly) {
  if (node.nodeType === 3) return escapeText(node.nodeValue || '');
  if (node.nodeType !== 1) return '';

  const el = /** @type {Element} */ (node);
  const tag = el.tagName;

  // ── inline ──
  if (INLINE_MAP[tag]) {
    // <code> inside <pre> is handled by the PRE branch.
    const inner = childrenToHtml(el, state, inlineOnly);
    return inner ? `<${INLINE_MAP[tag]}>${inner}</${INLINE_MAP[tag]}>` : '';
  }

  if (tag === 'BR') return '\n';

  if (tag === 'A') {
    const href = safeUrl(el.getAttribute('href') || '');
    const inner = childrenToHtml(el, state, inlineOnly);
    if (!inner) return '';
    return href ? `<a href="${escapeAttr(href)}">${inner}</a>` : inner;
  }

  if (tag === 'SPAN') {
    const inner = childrenToHtml(el, state, inlineOnly);
    if (el.hasAttribute('data-spoiler')) return `<tg-spoiler>${inner}</tg-spoiler>`;
    if (el.hasAttribute('data-inline-math')) return `<tg-math>${inner}</tg-math>`;
    if (el.hasAttribute('data-custom-emoji')) {
      const emojiId = (el.getAttribute('data-custom-emoji') || '').trim();
      if (!/^\d{1,32}$/.test(emojiId)) return inner;
      return `<tg-emoji emoji-id="${emojiId}">${inner || '⭐'}</tg-emoji>`;
    }
    if (el.hasAttribute('data-tg-time')) {
      const unix = parseInt(el.getAttribute('data-unix') || '', 10);
      if (!Number.isFinite(unix)) return inner;
      const fmt = el.getAttribute('data-format') || 'wDT';
      return `<tg-time unix="${unix}" format="${escapeAttr(fmt)}">${inner || String(unix)}</tg-time>`;
    }
    return inner;
  }

  if (tag === 'TG-EMOJI') {
    const emojiId = (el.getAttribute('emoji-id') || '').trim();
    const inner = childrenToHtml(el, state, inlineOnly);
    if (!/^\d{1,32}$/.test(emojiId)) return inner;
    return `<tg-emoji emoji-id="${emojiId}">${inner || '⭐'}</tg-emoji>`;
  }

  // Inside a table cell nothing below this point is allowed — unwrap it.
  if (inlineOnly) return childrenToHtml(el, state, true);

  // ── blocks ──
  if (BLOCK_MAP[tag]) {
    if (tag === 'UL' && isTaskList(el)) {
      const before = state.checklist.length;
      collectChecklist(el, state);
      if (!state.inlineChecklist) return '';
      return checklistToHtml(state.checklist.slice(before), state);
    }
    state.blocks += 1;
    // A list item holding a single paragraph reads better without the wrapper.
    const source = tag === 'LI' ? unwrapLoneParagraph(el) : el;
    let inner = childrenToHtml(source, state);
    if (!inner.trim() && tag !== 'LI') return '';
    if (
      state.isRtl &&
      tag !== 'UL' &&
      tag !== 'OL' &&
      detectBlockDir(source.textContent || '') === 'ltr'
    ) {
      inner = `${inner.startsWith('\u200E') ? '' : '\u200E'}${inner}${inner.endsWith('\u200E') ? '' : '\u200E'}`;
    }
    const name = BLOCK_MAP[tag];
    const start = tag === 'OL' && el.getAttribute('start') ? ` start="${escapeAttr(el.getAttribute('start'))}"` : '';
    return `<${name}${start}>${inner}</${name}>`;
  }

  if (tag === 'HR') {
    state.blocks += 1;
    return '<hr/>';
  }

  if (tag === 'BLOCKQUOTE') {
    state.blocks += 1;
    state.nested += 1;
    const inner = childrenToHtml(el, state);
    state.nested -= 1;
    const credit = el.getAttribute('data-attribution');
    const cite = credit ? `<cite>${escapeText(credit)}</cite>` : '';
    // A pull quote is <aside> in the API dialect; Bot API 10.5 supports arbitrary rich blocks in expandable quotes.
    if (el.hasAttribute('data-pullquote')) return `<aside>${inner}${cite}</aside>`;
    if (el.hasAttribute('data-expandable')) return `<blockquote expandable>${inner}${cite}</blockquote>`;
    return `<blockquote>${inner}${cite}</blockquote>`;
  }

  if (tag === 'PRE') {
    state.blocks += 1;
    const codeEl = el.querySelector('code');
    const language = (((codeEl && codeEl.className) || '').match(/language-([\w+#-]+)/) || [])[1];
    const body = escapeText((codeEl || el).textContent || '');
    return language
      ? `<pre><code class="language-${escapeAttr(language)}">${body}</code></pre>`
      : `<pre>${body}</pre>`;
  }

  if (tag === 'TABLE') return tableToHtml(el, state);

  if (tag === 'DETAILS') {
    state.blocks += 1;
    const summaryEl = el.querySelector('summary');
    const summary = escapeText(
      (summaryEl && summaryEl.textContent) || el.getAttribute('data-summary') || 'Details',
    );
    let inner = '';
    state.nested += 1;
    for (const child of el.childNodes) {
      if (child === summaryEl) continue;
      inner += nodeToHtml(child, state, false);
    }
    state.nested -= 1;
    return `<details open><summary>${summary}</summary>${inner}</details>`;
  }

  if (tag === 'IMG') {
    const src = safeMediaUrl(el.getAttribute('src') || '');
    if (!src) return '';
    state.blocks += 1;
    state.media += 1;
    return `<img src="${escapeAttr(src)}"/>${figcaptionOf(el)}`;
  }

  if (tag === 'VIDEO' || tag === 'AUDIO') {
    const src = safeMediaUrl(el.getAttribute('src') || '');
    if (!src) return '';
    state.blocks += 1;
    state.media += 1;
    const name = tag.toLowerCase();
    return `<${name} src="${escapeAttr(src)}"></${name}>${figcaptionOf(el)}`;
  }

  if (tag === 'DIV' && el.classList) {
    if (el.classList.contains('tg-math')) {
      state.blocks += 1;
      const formula = el.getAttribute('data-formula') || (el.textContent || '').replace(/^\$\$|\$\$$/g, '');
      return `<tg-math-block>${escapeText(formula)}</tg-math-block>`;
    }
    if (el.classList.contains('tg-gallery')) return galleryToHtml(el, state);
    if (el.classList.contains('tg-button-row')) return buttonRowToHtml(el, state);
    if (el.classList.contains('tg-document')) {
      const src = safeMediaUrl(el.getAttribute('data-src') || '');
      if (!src) return '';
      state.blocks += 1;
      state.media += 1;
      return `<tg-document src="${escapeAttr(src)}"></tg-document>${figcaptionOf(el)}`;
    }
    if (el.classList.contains('tg-thinking')) {
      const inner = childrenToHtml(el, state);
      if (!inner.trim()) return '';
      state.blocks += 1;
      return `<tg-thinking>${inner}</tg-thinking>`;
    }
    if (el.classList.contains('tg-map')) {
      const lat = parseFloat(el.getAttribute('data-lat'));
      const lon = parseFloat(el.getAttribute('data-lon'));
      // Range as well as NaN: a point off the globe is refused by Telegram, and
      // the error it sends back says nothing about which block caused it.
      if (!Number.isFinite(lat) || !Number.isFinite(lon)) return '';
      if (Math.abs(lat) > 90 || Math.abs(lon) > 180) return '';
      state.blocks += 1;
      return `<tg-map lat="${lat}" long="${lon}" zoom="${LIMITS.MAP_ZOOM_MIN}"/>`;
    }
  }

  // Anything else: keep the content, drop the wrapper.
  return childrenToHtml(el, state, inlineOnly);
}

/**
 * A list item whose only child is a paragraph renders as bare text.
 * @param {Element} li
 * @returns {Element}
 */
function unwrapLoneParagraph(li) {
  const children = Array.from(li.children);
  if (children.length === 1 && children[0].tagName === 'P') return children[0];
  return li;
}

/**
 * @param {Element} el
 * @returns {boolean}
 */
function isTaskList(el) {
  if (el.getAttribute('data-type') === 'taskList') return true;
  const items = el.querySelectorAll('li');
  for (const li of items) {
    if (li.querySelector('input[type="checkbox"]') || li.hasAttribute('data-checked')) return true;
  }
  return false;
}

/**
 * Pull task items out of the document for the separate checklist API.
 * @param {Element} el
 * @param {object} state
 */
function collectChecklist(el, state) {
  for (const li of el.querySelectorAll(':scope > li')) {
    const checkbox = li.querySelector('input[type="checkbox"]');
    const done = checkbox
      ? checkbox.checked || checkbox.getAttribute('checked') !== null
      : li.getAttribute('data-checked') === 'true';
    const text = (li.textContent || '').trim();
    if (text) state.checklist.push({ text, done: !!done });
  }
}

/**
 * Render collected task items as Rich HTML's own task list.
 *
 * A list item holding `<input type="checkbox">` is part of the documented Rich
 * HTML vocabulary, so Telegram draws real checkboxes — in a channel, a group or
 * a private chat alike, with the checked state preserved. This is the ordinary
 * way to put a checklist in a message; `sendChecklist` is the separate,
 * business-account-only *interactive* checklist.
 *
 * @param {Array<{ text: string, done: boolean }>} items
 * @param {object} state
 * @returns {string}
 */
function checklistToHtml(items, state) {
  if (!items.length) return '';
  state.blocks += 1 + items.length;
  const rows = items
    .map(
      (item) =>
        `<li><input type="checkbox"${item.done ? ' checked' : ''}>${escapeText(item.text)}</li>`,
    )
    .join('');
  return `<ul>${rows}</ul>`;
}

/**
 * The `<figcaption>` a media element or gallery may carry.
 *
 * Rich HTML puts the caption *after* the media it belongs to, and the caption
 * may name a source of its own:
 *
 *   <video src="…"/><figcaption>Clip title<cite>The Author</cite></figcaption>
 *
 * @param {Element} el
 * @returns {string}
 */
function figcaptionOf(el) {
  const caption = (el.getAttribute('data-caption') || '').trim();
  const credit = (el.getAttribute('data-credit') || '').trim();
  if (!caption && !credit) return '';
  const cite = credit ? `<cite>${escapeText(credit)}</cite>` : '';
  return `<figcaption>${escapeText(caption)}${cite}</figcaption>`;
}

/**
 * @param {Element} el
 * @param {object} state
 * @returns {string}
 */
function tableToHtml(el, state) {
  const rows = Array.from(el.querySelectorAll('tr'));
  if (!rows.length) return '';
  state.blocks += 1;

  const attrs = [];
  if (!el.hasAttribute('data-borderless')) attrs.push('bordered');
  if (el.hasAttribute('data-striped')) attrs.push('striped');
  if (el.hasAttribute('data-compact')) attrs.push('compact');
  const openTag = attrs.length ? `<table ${attrs.join(' ')}>` : '<table>';

  const captionText = (el.getAttribute('data-caption') || '').trim();
  const caption = captionText ? `<caption>${escapeText(captionText)}</caption>` : '';

  let body = '';
  for (const tr of rows) {
    const cells = Array.from(tr.querySelectorAll('th, td')).slice(0, LIMITS.TABLE_COLUMNS);
    if (!cells.length) continue;
    let row = '';
    for (const cell of cells) {
      const name = cell.tagName === 'TH' ? 'th' : 'td';
      const cellAttrs = [];
      const align = cell.getAttribute('data-align') || cell.getAttribute('align');
      if (align && ['left', 'center', 'right'].includes(align)) {
        cellAttrs.push(`align="${align}"`);
      }
      const valign = cell.getAttribute('data-valign') || cell.getAttribute('valign');
      if (valign && ['top', 'middle', 'bottom'].includes(valign)) {
        cellAttrs.push(`valign="${valign}"`);
      }
      const colspan = parseInt(cell.getAttribute('colspan') || '', 10);
      if (colspan > 1) cellAttrs.push(`colspan="${colspan}"`);
      const rowspan = parseInt(cell.getAttribute('rowspan') || '', 10);
      if (rowspan > 1) cellAttrs.push(`rowspan="${rowspan}"`);
      const attrStr = cellAttrs.length ? ` ${cellAttrs.join(' ')}` : '';
      // Table cells carry inline formatting only.
      row += `<${name}${attrStr}>${childrenToHtml(cell, state, true)}</${name}>`;
    }
    body += `<tr>${row}</tr>`;
  }
  return body ? `${openTag}${caption}${body}</table>` : '';
}

/**
 * @param {Element} el
 * @param {object} state
 * @returns {string}
 */
function galleryToHtml(el, state) {
  const attr = el.getAttribute('data-images') || '';
  const listed = attr.split(',').filter(Boolean);
  const sources = (
    listed.length
      ? listed
      : Array.from(el.querySelectorAll('img')).map((img) => img.getAttribute('src') || '')
  )
    .map((src) => safeMediaUrl(src))
    .filter(Boolean);

  if (!sources.length) return '';
  const wrapper = el.getAttribute('data-kind') === 'collage' ? 'tg-collage' : 'tg-slideshow';
  state.blocks += 1;
  state.media += sources.length;
  const items = sources
    .map((src) =>
      src.startsWith('tg://video?')
        ? `<video src="${escapeAttr(src)}"></video>`
        : `<img src="${escapeAttr(src)}"/>`,
    )
    .join('');
  return `<${wrapper}>${items}${figcaptionOf(el)}</${wrapper}>`;
}

/**
 * Serialize a Bot API 10.3+ interactive button row (`<tg-button-row>`).
 * @param {Element} el
 * @param {object} state
 * @returns {string}
 */
function buttonRowToHtml(el, state) {
  const label = (el.getAttribute('data-label') || el.textContent || '').trim();
  const btnType = el.getAttribute('data-btn-type') === 'copy_text' ? 'copy_text' : 'url';
  const style = ['primary', 'success', 'danger'].includes(el.getAttribute('data-style'))
    ? ` style="${el.getAttribute('data-style')}"`
    : '';
  const align = ['left', 'center', 'right'].includes(el.getAttribute('data-align'))
    ? ` align="${el.getAttribute('data-align')}"`
    : ' align="center"';
  if (!label) return '';

  if (btnType === 'copy_text') {
    const text = (el.getAttribute('data-url') || '').trim();
    if (!text) return '';
    state.blocks += 1;
    return `<tg-button-row${align}><tg-button type="copy_text"${style} text="${escapeAttr(text)}">${escapeText(label)}</tg-button></tg-button-row>`;
  }

  const url = safeUrl(el.getAttribute('data-url') || '', LINK_SCHEMES);
  if (!url) return '';
  state.blocks += 1;
  return `<tg-button-row${align}><tg-button type="url"${style} url="${escapeAttr(url)}">${escapeText(label)}</tg-button></tg-button-row>`;
}

/* ═══════════════════════════ Request bodies ═══════════════════════════ */

/**
 * Build the `InputRichMessage` object (Bot API 10.5).
 * @param {string} html
 * @param {{ isRtl?: boolean, skipEntityDetection?: boolean, media?: Array }} [options]
 * @returns {object}
 */
export function buildInputRichMessage(html, options = {}) {
  const richMessage = { html };
  const media = options.media || extractAttachedMedia(html);
  if (media && media.length > 0) richMessage.media = media;
  if (options.isRtl) richMessage.is_rtl = true;
  if (options.skipEntityDetection) richMessage.skip_entity_detection = true;
  return richMessage;
}

/**
 * Body for `sendRichMessage`.
 * @param {string} html
 * @param {string} chatId
 * @param {object} [options]
 * @returns {object}
 */
export function buildRichMessageBody(html, chatId, options = {}) {
  return { chat_id: chatId, rich_message: buildInputRichMessage(html, options) };
}

/**
 * Body for `sendRichMessageDraft`.
 * Drafts are private-chat only and need a non-zero draft_id.
 * @param {string} html
 * @param {string|number} chatId
 * @param {number} draftId
 * @param {object} [options]
 * @returns {object}
 */
export function buildDraftBody(html, chatId, draftId, options = {}) {
  return {
    chat_id: Number(chatId),
    draft_id: draftId,
    rich_message: buildInputRichMessage(html, options),
  };
}

/**
 * Body for `editMessageText` with rich content.
 * @param {string} html
 * @param {string} chatId
 * @param {string|number} messageId
 * @param {object} [options]
 * @returns {object}
 */
export function buildEditBody(html, chatId, messageId, options = {}) {
  return {
    chat_id: chatId,
    message_id: Number(messageId) || messageId,
    rich_message: buildInputRichMessage(html, options),
  };
}

/**
 * Body for `sendChecklist`.
 *
 * `InputChecklist` is `{ title, tasks }`, and each `InputChecklistTask` is
 * `{ id, text }` with a positive id unique within the checklist. There is no
 * per-task "done" flag on the sending side — a task can only be ticked
 * afterwards, through `markChecklistTasksAsDone` — so `done` is dropped here.
 *
 * `business_connection_id` is required by the method: a checklist is always
 * sent on behalf of a connected business account.
 *
 * @param {Array<{ text: string, done: boolean }>} items
 * @param {string} chatId
 * @param {{ title?: string, businessConnectionId?: string }} [options]
 * @returns {object}
 */
export function buildChecklistBody(items, chatId, options = {}) {
  const body = {
    chat_id: chatId,
    checklist: {
      title: options.title || '',
      tasks: (items || []).slice(0, LIMITS.CHECKLIST_TASKS).map((item, index) => ({
        id: index + 1,
        text: (item.text || '').slice(0, LIMITS.CHECKLIST_TASK_CHARS),
      })),
    },
  };
  if (options.businessConnectionId) {
    body.business_connection_id = options.businessConnectionId;
  }
  return body;
}

/**
 * Check a checklist against the documented limits before sending.
 * @param {Array<{ text: string }>} items
 * @returns {{ ok: boolean, reason?: 'empty'|'tasks'|'taskChars' }}
 */
export function checkChecklist(items) {
  const list = items || [];
  if (list.length === 0) return { ok: false, reason: 'empty' };
  if (list.length > LIMITS.CHECKLIST_TASKS) return { ok: false, reason: 'tasks' };
  for (const item of list) {
    if ((item.text || '').length > LIMITS.CHECKLIST_TASK_CHARS) {
      return { ok: false, reason: 'taskChars' };
    }
  }
  return { ok: true };
}

/**
 * Check a serialized message against the documented limits.
 * @param {{ chars: number, blocks: number, media: number }} stats
 * @returns {{ ok: boolean, reason?: 'chars'|'blocks'|'media' }}
 */
export function checkLimits(stats) {
  if (stats.chars > LIMITS.CHARS) return { ok: false, reason: 'chars' };
  if (stats.blocks > LIMITS.BLOCKS) return { ok: false, reason: 'blocks' };
  if (stats.media > LIMITS.MEDIA) return { ok: false, reason: 'media' };
  return { ok: true };
}

/**
 * Whether a chat ID addresses a private chat (drafts require one).
 * @param {string} chatId
 * @returns {boolean}
 */
export function isPrivateChatId(chatId) {
  return /^\d+$/.test(String(chatId || '').trim());
}
