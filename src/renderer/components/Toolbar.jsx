/**
 * Toolbar — the rounded strip above the editor:
 *
 *   ( ↶ )( ↷ )   ( Aa )( B )( list )( table )( link )( media )( Σ )
 *
 * History sits in its own group; the seven formatting buttons follow.
 *
 * Aa, B, list and media open a vertical menu; table, link and Σ act straight
 * away (insert a table, open the "Create link" panel, ask for a formula).
 * There is no emoji button: custom emoji are Premium-only entities that a bot
 * cannot send through the rich-message API.
 *
 * @module components/Toolbar
 */

import { useCallback, useRef, useState } from 'react';
import ActionMenu from './ActionMenu.jsx';
import EmojiPalette from './EmojiPalette.jsx';
import Popover from './Popover.jsx';
import {
  BoldIcon,
  BulletListIcon,
  EmojiIcon,
  FormulaIcon,
  ImageIcon,
  LinkIcon,
  RedoIcon,
  TableIcon,
  TextStyleIcon,
  UndoIcon,
  WandIcon,
} from './Icons.jsx';
import {
  BOT_API_105_ACTIONS,
  LINK_MENU_ACTIONS,
  LIST_ACTIONS,
  MEDIA_MENU_ACTIONS,
  STYLE_MENU_ACTIONS,
  TABLE_MENU_ACTIONS,
  TEXT_STYLE_ACTIONS,
  insertFormula,
  insertTable,
} from '../lib/editor-actions.js';
import { useI18n } from '../i18n/index.js';

/**
 * A single outlined toolbar pill.
 * @param {{
 *   icon: Function,
 *   label: string,
 *   onClick: (event: React.MouseEvent) => void,
 *   active?: boolean,
 *   disabled?: boolean,
 *   wide?: boolean,
 *   buttonRef?: React.Ref<HTMLButtonElement>,
 * }} props
 */
function TbButton({
  icon: Icon,
  label,
  onClick,
  active = false,
  disabled = false,
  wide = false,
  buttonRef,
}) {
  return (
    <button
      ref={buttonRef}
      type="button"
      className={`tb-btn${wide ? ' wide' : ''}${active ? ' active' : ''}`}
      onMouseDown={(event) => event.preventDefault()}
      onClick={onClick}
      disabled={disabled}
      title={label}
      aria-label={label}
    >
      <Icon size={20} />
    </button>
  );
}

/**
 * @param {{ editor: object|null, ctx: object }} props
 */
export default function Toolbar({ editor, ctx }) {
  const { t } = useI18n();
  const [menu, setMenu] = useState(null);
  const formattingRef = useRef(null);
  const styleRef = useRef(null);
  const listRef = useRef(null);
  const tableRef = useRef(null);
  const linkRef = useRef(null);
  const mediaRef = useRef(null);
  const emojiRef = useRef(null);
  const api105Ref = useRef(null);

  const close = useCallback(() => setMenu(null), []);
  const toggle = useCallback((id) => setMenu((prev) => (prev === id ? null : id)), []);

  /** Run a menu action, closing the menu first. */
  const run = useCallback(
    (action) => {
      close();
      if (!editor) return;
      Promise.resolve(action.run(editor, ctx)).catch(() =>
        ctx.notify('toast.networkError', 'error'),
      );
    },
    [editor, ctx, close],
  );

  /** Run a direct (menu-less) toolbar command. */
  const direct = useCallback(
    (fn) => {
      close();
      if (!editor) return;
      Promise.resolve(fn(editor, ctx)).catch(() => ctx.notify('toast.networkError', 'error'));
    },
    [editor, ctx, close],
  );

  const menus = [
    { id: 'formatting', actions: TEXT_STYLE_ACTIONS, anchor: formattingRef, align: 'start' },
    { id: 'style', actions: STYLE_MENU_ACTIONS, anchor: styleRef, align: 'start' },
    { id: 'list', actions: LIST_ACTIONS, anchor: listRef, align: 'start' },
    { id: 'table', actions: TABLE_MENU_ACTIONS, anchor: tableRef, align: 'center' },
    { id: 'link', actions: LINK_MENU_ACTIONS, anchor: linkRef, align: 'center' },
    { id: 'media', actions: MEDIA_MENU_ACTIONS, anchor: mediaRef, align: 'center' },
    { id: 'api105', actions: BOT_API_105_ACTIONS, anchor: api105Ref, align: 'end' },
  ];

  const canUndo = !!editor && editor.can().undo();
  const canRedo = !!editor && editor.can().redo();

  return (
    <div className="tfr-toolbar">
      <div className="tb-group">
        <TbButton
          icon={UndoIcon}
          label={t('toolbar.undo')}
          disabled={!canUndo}
          onClick={() => editor && editor.chain().focus().undo().run()}
        />
        <TbButton
          icon={RedoIcon}
          label={t('toolbar.redo')}
          disabled={!canRedo}
          onClick={() => editor && editor.chain().focus().redo().run()}
        />
      </div>

      <div className="tb-group">
        <TbButton
          buttonRef={formattingRef}
          icon={TextStyleIcon}
          label={t('toolbar.formatting')}
          wide
          active={menu === 'formatting'}
          onClick={() => toggle('formatting')}
        />
        <TbButton
          buttonRef={styleRef}
          icon={BoldIcon}
          label={t('toolbar.textStyle')}
          active={menu === 'style'}
          onClick={() => toggle('style')}
        />
        <TbButton
          buttonRef={listRef}
          icon={BulletListIcon}
          label={t('toolbar.lists')}
          active={menu === 'list'}
          onClick={() => toggle('list')}
        />
        <TbButton
          buttonRef={tableRef}
          icon={TableIcon}
          label={t('toolbar.table')}
          active={menu === 'table' || (!!editor && editor.isActive('table'))}
          onClick={() => {
            if (editor && editor.isActive('table')) toggle('table');
            else direct(insertTable);
          }}
        />
        <TbButton
          buttonRef={linkRef}
          icon={LinkIcon}
          label={t('toolbar.link')}
          active={menu === 'link' || (!!editor && editor.isActive('link'))}
          onClick={() => toggle('link')}
        />
        <TbButton
          buttonRef={mediaRef}
          icon={ImageIcon}
          label={t('toolbar.media')}
          active={menu === 'media'}
          onClick={() => toggle('media')}
        />
        <TbButton
          icon={FormulaIcon}
          label={t('toolbar.formula')}
          onClick={() => direct(insertFormula)}
        />
        <TbButton
          buttonRef={emojiRef}
          icon={EmojiIcon}
          label={t('toolbar.emoji')}
          active={menu === 'emoji'}
          onClick={() => toggle('emoji')}
        />
        <TbButton
          buttonRef={api105Ref}
          icon={WandIcon}
          label={t('toolbar.api105')}
          active={menu === 'api105'}
          onClick={() => toggle('api105')}
        />
      </div>

      {menus.map((config) => (
        <Popover
          key={config.id}
          open={menu === config.id}
          anchorEl={config.anchor.current}
          align={config.align}
          onClose={close}
        >
          <ActionMenu actions={config.actions} editor={editor} ctx={ctx} onRun={run} />
        </Popover>
      ))}

      <Popover
        open={menu === 'emoji'}
        anchorEl={emojiRef.current}
        align="end"
        className="popover-palette"
        onClose={close}
      >
        <EmojiPalette
          open={menu === 'emoji'}
          onPick={(item) => {
            if (!editor) return;
            editor
              .chain()
              .focus()
              .insertCustomEmoji({
                emojiId: item.id,
                emoji: item.emoji || '⭐',
                thumbId: item.thumbId || '',
              })
              .run();
          }}
        />
      </Popover>
    </div>
  );
}
