import { TABS } from './useWorkspaceTab.js';

const TAB_LABELS = { household: 'Household', settings: 'Settings' };

export default function WorkspaceTabs({ tab, onSelect }) {
  function onKeyDown(event) {
    const index = TABS.indexOf(tab);
    const next = event.key === 'ArrowRight' ? TABS[(index + 1) % TABS.length]
      : event.key === 'ArrowLeft' ? TABS[(index - 1 + TABS.length) % TABS.length]
        : event.key === 'Home' ? TABS[0] : event.key === 'End' ? TABS.at(-1) : null;
    if (!next) return;
    event.preventDefault();
    onSelect(next);
    document.getElementById(`workspace-tab-${next}`)?.focus();
  }

  return <div className="workspace-tabs" role="tablist" aria-label="Workspace sections" onKeyDown={onKeyDown}>
    {TABS.map(name => <button key={name} type="button" role="tab" id={`workspace-tab-${name}`}
      aria-selected={tab === name} aria-controls={`workspace-panel-${name}`} tabIndex={tab === name ? 0 : -1}
      className="workspace-tab" onClick={() => onSelect(name)}>{TAB_LABELS[name]}</button>)}
  </div>;
}
