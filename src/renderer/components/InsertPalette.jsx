/**
 * InsertPalette — full-featured categorized command hub behind the wand button.
 * Surfaces every registered block, inline format, media tool, and Bot API 10.5
 * capability with category tabs, live search, active states, and badges.
 *
 * @module components/InsertPalette
 */

import { useMemo, useState } from 'react';
import { CheckIcon, SearchIcon } from './Icons.jsx';
import {
  filterActions,
  isActionActive,
  isActionEnabled,
  paletteGroups,
} from '../lib/editor-actions.js';
import { useI18n } from '../i18n/index.js';

/**
 * @param {{ editor: object|null, onRun: (action: object) => void }} props
 */
export default function InsertPalette({ editor, onRun }) {
  const { t } = useI18n();
  const [query, setQuery] = useState('');
  const [category, setCategory] = useState('all');

  const groups = useMemo(() => paletteGroups(), []);

  const visibleGroups = useMemo(() => {
    const selected = category === 'all' ? groups : groups.filter((g) => g.id === category);
    return selected
      .map((g) => ({
        ...g,
        actions: filterActions(g.actions, query, t),
      }))
      .filter((g) => g.actions.length > 0);
  }, [groups, category, query, t]);

  return (
    <div className="palette">
      <div className="palette-search">
        <SearchIcon size={16} />
        <input
          type="text"
          value={query}
          placeholder={t('palette.search')}
          onChange={(event) => setQuery(event.target.value)}
          autoFocus
        />
      </div>

      <div className="palette-tabs" role="tablist">
        <button
          type="button"
          role="tab"
          aria-selected={category === 'all'}
          className={`palette-tab${category === 'all' ? ' active' : ''}`}
          onClick={() => setCategory('all')}
        >
          {t('palette.catAll')}
        </button>
        {groups.map((g) => (
          <button
            key={g.id}
            type="button"
            role="tab"
            aria-selected={category === g.id}
            className={`palette-tab${category === g.id ? ' active' : ''}`}
            onClick={() => setCategory(g.id)}
          >
            {t(g.titleKey)}
          </button>
        ))}
      </div>

      <div className="palette-list">
        {visibleGroups.length === 0 && <div className="palette-empty">{t('palette.empty')}</div>}
        {visibleGroups.map((group) => (
          <div key={group.id} className="palette-section">
            <div className="palette-section-title">{t(group.titleKey)}</div>
            {group.actions.map((action) => {
              const Icon = action.icon;
              const active = isActionActive(action, editor);
              return (
                <button
                  key={action.id}
                  type="button"
                  className={`menu-item${active ? ' active' : ''}`}
                  disabled={!isActionEnabled(action, editor)}
                  onClick={() => onRun(action)}
                >
                  <span className="menu-icon">
                    <Icon size={18} />
                  </span>
                  <span className="menu-label">{t(action.i18nKey)}</span>
                  {action.badge && <span className="menu-badge">{action.badge}</span>}
                  {action.hint && <span className="menu-hint">{action.hint}</span>}
                  {active && (
                    <span className="menu-check">
                      <CheckIcon size={14} />
                    </span>
                  )}
                </button>
              );
            })}
          </div>
        ))}
      </div>
    </div>
  );
}
