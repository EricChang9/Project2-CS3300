import { useEffect, useRef } from 'react';

function memberName(member, user) {
  const self = member.uid === user.uid;
  return member.username || member.displayName || member.email?.split('@')[0]
    || (self ? user.displayName || user.email?.split('@')[0] : null) || member.uid;
}

/** Inline dropdown listing a household's members; closes on outside click or Escape. */
export default function HousematesMenu({ household, user }) {
  const menu = useRef(null);

  useEffect(() => {
    function close(event) {
      const details = menu.current;
      if (!details?.open) return;
      if (event.type === 'keydown') {
        if (event.key !== 'Escape') return;
        details.open = false;
        details.querySelector('summary')?.focus();
      } else if (!details.contains(event.target)) details.open = false;
    }
    document.addEventListener('pointerdown', close);
    document.addEventListener('keydown', close);
    return () => {
      document.removeEventListener('pointerdown', close);
      document.removeEventListener('keydown', close);
    };
  }, []);

  const members = household.members.map(member => ({ ...member, name: memberName(member, user) }));
  return <details className="housemates-menu" ref={menu}>
    <summary>
      <span className="avatar-stack" aria-hidden="true">{members.slice(0, 3).map(member =>
        <span key={member.uid} className="avatar">{member.name.charAt(0).toUpperCase()}</span>)}</span>
      Housemates <span className="count-badge">{members.length}</span>
      <span className="chevron" aria-hidden="true" />
    </summary>
    <ul className="member-list">{members.map(member => <li key={member.uid}>
      <span className="avatar" aria-hidden="true">{member.name.charAt(0).toUpperCase()}</span>
      <div><strong>{member.name}</strong>{member.uid === user.uid && <span className="self-label">You</span>}</div>
      {member.uid === household.createdBy && <span className="tag">Created this home</span>}
    </li>)}</ul>
  </details>;
}
