/**
 * AutomationSheet — Local HTTP API (127.0.0.1:24563), Background Foreground
 * Service control, Drafts manager, Internal Skills & Author Voice builder,
 * and Agent-User Handoff approval flow.
 *
 * @module components/AutomationSheet
 */

import { useCallback, useEffect, useState } from 'react';
import { CloseIcon } from './Icons.jsx';
import { useI18n } from '../i18n/index.js';

/**
 * @param {{
 *   open: boolean,
 *   onClose: () => void,
 *   currentHtml: string,
 *   currentMode: string,
 *   currentIsRtl: boolean,
 *   onLoadDraft: (draft: object) => void,
 *   notify: (key: string, type?: string) => void,
 * }} props
 */
export default function AutomationSheet({
  open,
  onClose,
  currentHtml,
  currentMode,
  currentIsRtl,
  onLoadDraft,
  notify,
}) {
  const { t } = useI18n();
  const auto = window.app && window.app.automation;

  const [tab, setTab] = useState('http');
  const [httpState, setHttpState] = useState({ running: false, host: '127.0.0.1', port: 24563, lastError: '' });
  const [handoff, setHandoff] = useState({ status: 'idle' });
  const [drafts, setDrafts] = useState([]);
  const [skills, setSkills] = useState([]);
  const [samples, setSamples] = useState([]);

  const [draftTitle, setDraftTitle] = useState('');
  const [sampleText, setSampleText] = useState('');
  const [skillName, setSkillName] = useState('');
  const [skillInstr, setSkillInstr] = useState('');
  const [busy, setBusy] = useState(false);

  const refreshAll = useCallback(async () => {
    if (!auto) return;
    try {
      const [st, dr, sk, sm] = await Promise.all([
        auto.httpStatus(),
        auto.listDrafts(),
        auto.listSkills(),
        auto.listSamples(),
      ]);
      if (st && st.ok) {
        setHttpState({
          running: !!st.running,
          host: st.host || '127.0.0.1',
          port: st.port || 24563,
          lastError: st.lastError || '',
        });
        if (st.handoff) setHandoff(st.handoff);
      }
      if (dr && dr.ok) setDrafts(dr.drafts || []);
      if (sk && sk.ok) setSkills(sk.skills || []);
      if (sm && sm.ok) setSamples(sm.samples || []);
    } catch {
      // ignore transient bridge errors
    }
  }, [auto]);

  useEffect(() => {
    if (!open) return undefined;
    refreshAll();
    const timer = setInterval(refreshAll, 3000);
    return () => clearInterval(timer);
  }, [open, refreshAll]);

  if (!open) return null;

  const toggleService = async () => {
    if (!auto) return;
    setBusy(true);
    try {
      const res = httpState.running ? await auto.httpStop() : await auto.httpStart();
      if (res && res.ok) {
        setHttpState({
          running: !!res.running,
          host: res.host || '127.0.0.1',
          port: res.port || 24563,
          lastError: res.lastError || '',
        });
      }
    } finally {
      setBusy(false);
    }
  };

  const handleSaveCurrentDraft = async () => {
    if (!auto) return;
    setBusy(true);
    try {
      await auto.createDraft({
        title: draftTitle.trim() || t('auto.untitledDraft'),
        html: currentHtml || '',
        mode: currentMode || 'rich',
        isRtl: !!currentIsRtl,
        source: 'user',
      });
      setDraftTitle('');
      await refreshAll();
      notify('auto.draftSaved');
    } finally {
      setBusy(false);
    }
  };

  const handleSendDraft = async (draft) => {
    if (!auto) return;
    setBusy(true);
    try {
      const res = await auto.sendDraft({ draftId: draft.id });
      if (res && res.ok) notify('toast.sent');
      else notify('toast.networkError', 'error');
    } finally {
      setBusy(false);
    }
  };

  const handleDeleteDraft = async (id) => {
    if (!auto) return;
    await auto.deleteDraft(id);
    await refreshAll();
  };

  const handleToggleSkill = async (skill) => {
    if (!auto) return;
    await auto.updateSkill({ id: skill.id, enabled: !skill.enabled });
    await refreshAll();
  };

  const handleDeleteSkill = async (id) => {
    if (!auto) return;
    await auto.deleteSkill(id);
    await refreshAll();
  };

  const handleCreateSkill = async () => {
    if (!auto || !skillName.trim() || !skillInstr.trim()) return;
    await auto.createSkill({
      name: skillName.trim(),
      description: '',
      instructions: skillInstr.trim(),
      type: 'custom',
      enabled: true,
    });
    setSkillName('');
    setSkillInstr('');
    await refreshAll();
    notify('auto.skillSaved');
  };

  const handleSaveSampleForAgent = async () => {
    if (!auto || !sampleText.trim()) return;
    await auto.addSample(sampleText.trim());
    setSampleText('');
    await refreshAll();
    notify('auto.sampleSaved');
  };

  const handleBuildVoiceSkillNow = async () => {
    if (!auto || !sampleText.trim()) return;
    const text = sampleText.trim();
    await auto.addSample(text);
    await auto.createSkill({
      name: t('auto.authorVoiceSkillName'),
      description: t('auto.authorVoiceDesc'),
      instructions: `Write strictly in the author's personal voice, dialect, tone, and phrasing based on this writing sample:\n\n${text}`,
      type: 'author_voice',
      enabled: true,
    });
    setSampleText('');
    await refreshAll();
    notify('auto.skillSaved');
  };

  const handleApproveHandoff = async () => {
    if (!auto) return;
    await auto.approveHandoff({});
    await refreshAll();
    notify('auto.handoffApproved');
  };

  return (
    <div
      className="overlay"
      onMouseDown={(event) => event.target === event.currentTarget && onClose()}
    >
      <div className="sheet">
        <div className="sheet-head">
          <h3>{t('auto.title')}</h3>
          <button
            type="button"
            className="sheet-close"
            aria-label={t('dialog.cancel')}
            onClick={onClose}
          >
            <CloseIcon size={16} />
          </button>
        </div>

        <div className="auto-tabs">
          <button
            type="button"
            className={`auto-tab${tab === 'http' ? ' active' : ''}`}
            onClick={() => setTab('http')}
          >
            {t('auto.tabHttp')}
          </button>
          <button
            type="button"
            className={`auto-tab${tab === 'drafts' ? ' active' : ''}`}
            onClick={() => setTab('drafts')}
          >
            {t('auto.tabDrafts')} ({drafts.length})
          </button>
          <button
            type="button"
            className={`auto-tab${tab === 'skills' ? ' active' : ''}`}
            onClick={() => setTab('skills')}
          >
            {t('auto.tabSkills')} ({skills.filter((s) => s.enabled).length})
          </button>
        </div>

        <div className="sheet-body">
          {!auto && <div className="auto-empty">{t('auto.androidOnly')}</div>}

          {auto && tab === 'http' && (
            <div className="auto-stack">
              <div className="auto-card">
                <div className="auto-row">
                  <span className={`auto-dot${httpState.running ? ' on' : ''}`} />
                  <div className="auto-meta">
                    <div className="auto-card-title">
                      {httpState.running ? t('auto.running') : t('auto.stopped')}
                    </div>
                    <div className="auto-card-sub">
                      http://{httpState.host}:{httpState.port}
                    </div>
                  </div>
                  <button
                    type="button"
                    className={`dialog-btn${httpState.running ? '' : ' primary'}`}
                    disabled={busy}
                    onClick={toggleService}
                  >
                    {httpState.running ? t('auto.stop') : t('auto.start')}
                  </button>
                </div>
                {httpState.lastError && <div className="auto-error">{httpState.lastError}</div>}
              </div>

              {handoff && handoff.status === 'waiting_for_user' && (
                <div className="auto-card auto-handoff">
                  <div className="auto-card-title">{t('auto.handoffWaiting')}</div>
                  <div className="auto-card-sub">{handoff.prompt}</div>
                  <button
                    type="button"
                    className="dialog-btn primary"
                    onClick={handleApproveHandoff}
                  >
                    {t('auto.handoffApprove')}
                  </button>
                </div>
              )}

              <div className="auto-card">
                <div className="auto-card-title">{t('auto.endpointsTitle')}</div>
                <pre className="auto-code">{`GET  /api/health
GET  /api/drafts
POST /api/drafts       {title, html, isRtl}
PUT  /api/drafts/:id   {title, html}
POST /api/send         {html | draftId, chatId?}
GET  /api/skills/active
POST /api/skills       {name, instructions, type}
GET  /api/author-samples
POST /api/handoff/request
GET  /api/handoff/status?wait=1
GET  /api/emoji-packs
POST /api/emoji-packs  {url | name}`}</pre>
              </div>
            </div>
          )}

          {auto && tab === 'drafts' && (
            <div className="auto-stack">
              <div className="auto-form">
                <input
                  className="dialog-input"
                  type="text"
                  value={draftTitle}
                  placeholder={t('auto.draftTitlePlaceholder')}
                  onChange={(e) => setDraftTitle(e.target.value)}
                />
                <button
                  type="button"
                  className="dialog-btn primary"
                  disabled={busy}
                  onClick={handleSaveCurrentDraft}
                >
                  {t('auto.saveCurrentDraft')}
                </button>
              </div>

              {drafts.length === 0 && <div className="auto-empty">{t('auto.noDrafts')}</div>}
              {drafts.map((d) => (
                <div key={d.id} className="auto-card">
                  <div className="auto-row">
                    <div className="auto-meta">
                      <div className="auto-card-title">{d.title}</div>
                      <div className="auto-card-sub">
                        {d.source === 'agent' ? 'Agent' : 'User'} • {d.id}
                      </div>
                    </div>
                  </div>
                  <div className="auto-actions">
                    <button
                      type="button"
                      className="dialog-btn"
                      onClick={() => {
                        onLoadDraft(d);
                        onClose();
                      }}
                    >
                      {t('auto.loadInEditor')}
                    </button>
                    <button
                      type="button"
                      className="dialog-btn primary"
                      disabled={busy}
                      onClick={() => handleSendDraft(d)}
                    >
                      {t('auto.sendNow')}
                    </button>
                    <button
                      type="button"
                      className="dialog-btn"
                      onClick={() => handleDeleteDraft(d.id)}
                    >
                      {t('auto.delete')}
                    </button>
                  </div>
                </div>
              ))}
            </div>
          )}

          {auto && tab === 'skills' && (
            <div className="auto-stack">
              {skills.map((s) => (
                <div key={s.id} className="auto-card">
                  <label className="auto-skill-row">
                    <input
                      type="checkbox"
                      checked={!!s.enabled}
                      onChange={() => handleToggleSkill(s)}
                    />
                    <div className="auto-meta">
                      <div className="auto-card-title">{s.name}</div>
                      {s.description && <div className="auto-card-sub">{s.description}</div>}
                    </div>
                    {!s.builtin && (
                      <button
                        type="button"
                        className="dialog-btn"
                        onClick={() => handleDeleteSkill(s.id)}
                      >
                        {t('auto.delete')}
                      </button>
                    )}
                  </label>
                </div>
              ))}

              <div className="auto-card">
                <div className="auto-card-title">{t('auto.authorVoiceTitle')}</div>
                <div className="auto-card-sub">
                  {t('auto.authorVoiceHint')} ({samples.length})
                </div>
                <textarea
                  className="auto-textarea"
                  rows={3}
                  value={sampleText}
                  placeholder={t('auto.authorVoicePlaceholder')}
                  onChange={(e) => setSampleText(e.target.value)}
                />
                <div className="auto-actions">
                  <button
                    type="button"
                    className="dialog-btn"
                    disabled={!sampleText.trim()}
                    onClick={handleSaveSampleForAgent}
                  >
                    {t('auto.saveSampleForAgent')}
                  </button>
                  <button
                    type="button"
                    className="dialog-btn primary"
                    disabled={!sampleText.trim()}
                    onClick={handleBuildVoiceSkillNow}
                  >
                    {t('auto.createVoiceSkill')}
                  </button>
                </div>
              </div>

              <div className="auto-card">
                <div className="auto-card-title">{t('auto.newSkillTitle')}</div>
                <input
                  className="dialog-input"
                  type="text"
                  value={skillName}
                  placeholder={t('auto.skillNamePlaceholder')}
                  onChange={(e) => setSkillName(e.target.value)}
                />
                <textarea
                  className="auto-textarea"
                  rows={2}
                  value={skillInstr}
                  placeholder={t('auto.skillInstrPlaceholder')}
                  onChange={(e) => setSkillInstr(e.target.value)}
                />
                <button
                  type="button"
                  className="dialog-btn primary"
                  disabled={!skillName.trim() || !skillInstr.trim()}
                  onClick={handleCreateSkill}
                >
                  {t('auto.addSkill')}
                </button>
              </div>
            </div>
          )}
        </div>
      </div>
    </div>
  );
}
