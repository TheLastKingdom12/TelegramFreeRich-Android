/**
 * SelectionBar — floating formatting strip that appears whenever text is
 * selected in the editor, matching Telegram Desktop's selection formatting
 * menu (Bold, Italic, Underline, Strikethrough, Spoiler, Quote, Monospace,
 * Create link, Date, Clear formatting).
 *
 * Docked cleanly at the top of the editor viewport so it never collides with
 * Android's native Copy/Cut/Paste selection handles.
 *
 * @module components/SelectionBar
 */

import { useEffect, useState } from 'react';
import {
  BoldIcon,
  ClearFormatIcon,
  CodeIcon,
  ItalicIcon,
  LinkIcon,
  QuoteIcon,
  SpoilerIcon,
  StrikeIcon,
  UnderlineIcon,
  WandIcon,
} from './Icons.jsx';
import { BOT_API_105_ACTIONS, insertLink } from '../lib/editor-actions.js';
import { useI18n } from '../i18n/index.js';

const insertTimeAction = BOT_API_105_ACTIONS.find((a) => a.id === 'insertTime');

/**
 * @param {{ editor: object|null, ctx: object }} props
 */
export default function SelectionBar({ editor, ctx }) {
  const { t } = useI18n();
  const [visible, setVisible] = useState(false);

  useEffect(() => {
    if (!editor) return undefined;
    const sync = () => {
      const { from, to, empty } = editor.state.selection;
      const hasText = !empty && to > from && editor.state.doc.textBetween(from, to).trim().length > 0;
      setVisible(hasText && !editor.isActive('codeBlock'));
    };
    sync();
    editor.on('selectionUpdate', sync);
    editor.on('transaction', sync);
    return () => {
      editor.off('selectionUpdate', sync);
      editor.off('transaction', sync);
    };
  }, [editor]);

  if (!editor || !visible) return null;

  const items = [
    {
      id: 'bold',
      title: t('format.bold'),
      icon: BoldIcon,
      active: editor.isActive('bold'),
      run: () => editor.chain().focus().toggleBold().run(),
    },
    {
      id: 'italic',
      title: t('format.italic'),
      icon: ItalicIcon,
      active: editor.isActive('italic'),
      run: () => editor.chain().focus().toggleItalic().run(),
    },
    {
      id: 'underline',
      title: t('format.underline'),
      icon: UnderlineIcon,
      active: editor.isActive('underline'),
      run: () => editor.chain().focus().toggleUnderline().run(),
    },
    {
      id: 'strike',
      title: t('format.strike'),
      icon: StrikeIcon,
      active: editor.isActive('strike'),
      run: () => editor.chain().focus().toggleStrike().run(),
    },
    {
      id: 'spoiler',
      title: t('format.spoiler'),
      icon: SpoilerIcon,
      active: editor.isActive('spoiler'),
      run: () => editor.chain().focus().toggleSpoiler().run(),
    },
    {
      id: 'quote',
      title: t('block.quote'),
      icon: QuoteIcon,
      active: editor.isActive('blockquote'),
      run: () => editor.chain().focus().toggleBlockquote().run(),
    },
    {
      id: 'code',
      title: t('format.code'),
      icon: CodeIcon,
      active: editor.isActive('code'),
      run: () => editor.chain().focus().toggleCode().run(),
    },
    {
      id: 'link',
      title: t('link.create'),
      icon: LinkIcon,
      active: editor.isActive('link'),
      run: () => insertLink(editor, ctx),
    },
    {
      id: 'date',
      title: t('api105.insertTime'),
      icon: WandIcon,
      active: false,
      run: () => insertTimeAction && insertTimeAction.run(editor, ctx),
    },
    {
      id: 'clear',
      title: t('format.clear'),
      icon: ClearFormatIcon,
      active: false,
      run: () => editor.chain().focus().unsetAllMarks().run(),
    },
  ];

  return (
    <div className="selection-bar" role="toolbar" aria-label={t('toolbar.formatting')}>
      {items.map((item) => {
        const Icon = item.icon;
        return (
          <button
            key={item.id}
            type="button"
            className={`sb-btn${item.active ? ' active' : ''}`}
            title={item.title}
            aria-label={item.title}
            onMouseDown={(event) => event.preventDefault()}
            onClick={() => Promise.resolve(item.run()).catch(() => {})}
          >
            <Icon size={17} />
          </button>
        );
      })}
    </div>
  );
}
