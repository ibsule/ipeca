import { useEffect, useState } from 'react';
import type { FormEvent } from 'react';
import { api, date } from './api';

/** Advances only the signed-in user's persisted demo calendar. */
export function BusinessDateControl({ value, disabled, onChanged }: {
  value: string; disabled: boolean; onChanged: (date: string) => void;
}) {
  const [editing, setEditing] = useState(false);
  const [draft, setDraft] = useState(value);
  const [saving, setSaving] = useState(false);
  const [error, setError] = useState('');
  useEffect(() => setDraft(value), [value]);

  async function save(event: FormEvent) {
    event.preventDefault();
    const selectedDate = new FormData(event.currentTarget as HTMLFormElement).get('date') as string;
    setSaving(true); setError('');
    try {
      await api<void>('policy/demo/business-date', { method: 'PUT', body: JSON.stringify({ date: selectedDate }) });
      setDraft(selectedDate); onChanged(selectedDate); setEditing(false);
    } catch (cause) {
      setError(cause instanceof Error ? cause.message : 'The demo date could not be saved.');
    } finally { setSaving(false); }
  }

  if (!editing) return <span>Business date <strong>{value ? date(value) : 'Loading…'}</strong>{' '}
    <button className="text-button" disabled={disabled || !value} onClick={() => { setError(''); setEditing(true); }}>Change demo date</button></span>;
  return <form className="date-control" onSubmit={event => void save(event)}>
    <label htmlFor="business-date">Demo date</label>
    <input id="business-date" name="date" type="date" value={draft} onChange={event => setDraft(event.target.value)}
      min="0001-01-01" max="9998-12-31" required disabled={disabled || saving} />
    <button disabled={disabled || saving}>{saving ? 'Saving…' : 'Set date'}</button>
    <button type="button" className="text-button" disabled={saving} onClick={() => setEditing(false)}>Close</button>
    {error && <span role="alert" className="date-error">{error}</span>}
  </form>;
}
