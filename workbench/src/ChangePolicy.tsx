import { useEffect, useRef, useState } from 'react';
import type { FormEvent } from 'react';
import { date, money } from './api';
import type { PolicyRequest, PolicyVersion } from './api';

type Endorsement = 'CHANGE_SUM_INSURED' | 'ADD_VEHICLE' | 'REMOVE_VEHICLE';

/** Captures a change against the authoritative version and lets the backend calculate its adjustment. */
export function ChangePolicy({ mode, policyId, version, businessDate, busy, error, onClose, onSubmit }: {
  mode: 'endorse' | 'cancel'; policyId: string; version: PolicyVersion; businessDate: string;
  busy: boolean; error: string; onClose: () => void; onSubmit: (request: PolicyRequest) => Promise<void>;
}) {
  const dialog = useRef<HTMLDialogElement>(null);
  const [type, setType] = useState<Endorsement>('CHANGE_SUM_INSURED');
  const [itemId, setItemId] = useState(version.vehicles[0].itemId);
  const [amount, setAmount] = useState('10950000.00');
  useEffect(() => { dialog.current?.showModal(); }, []);
  const cancelling = mode === 'cancel';
  const removing = type === 'REMOVE_VEHICLE';

  async function submit(event: FormEvent) {
    event.preventDefault();
    const body: Record<string, unknown> = { expectedVersion: version.version, effectiveDate: businessDate };
    if (!cancelling) {
      body.type = type;
      body.itemId = type === 'ADD_VEHICLE' ? crypto.randomUUID() : itemId;
      if (!removing) body.sumInsured = amount;
    }
    await onSubmit({ key: crypto.randomUUID(), path: `policy/policies/${policyId}/${cancelling ? 'cancellations' : 'endorsements'}`, body });
  }

  return <dialog ref={dialog} onCancel={event => { event.preventDefault(); if (!busy) onClose(); }} aria-labelledby="change-title">
    <form onSubmit={event => void submit(event)}><div className="section-heading"><div>
      <p className="eyebrow">MTR-{policyId.slice(0, 8).toUpperCase()}</p>
      <h2 id="change-title">{cancelling ? 'Cancel this policy' : 'Change vehicle coverage'}</h2></div>
      <button type="button" className="text-button" disabled={busy} onClick={onClose}>Close</button></div>
      <div className="form-summary"><span>Effective date</span><strong>{date(businessDate)}</strong>
        <span>Current version</span><strong>{version.version}</strong>
        <span>Original expiry</span><strong>{date(version.originalExpiry)}</strong></div>
      {cancelling ? <div className="notice pending">Coverage ends at the start of {date(businessDate)}. Accounting will record the return premium for unused coverage.</div> : <>
        <label htmlFor="endorsement-type">Coverage change</label>
        <select id="endorsement-type" value={type} disabled={busy} onChange={event => setType(event.target.value as Endorsement)}>
          <option value="CHANGE_SUM_INSURED">Change sum insured</option><option value="ADD_VEHICLE">Add a vehicle</option>
          <option value="REMOVE_VEHICLE" disabled={version.vehicles.length < 2}>Remove a vehicle</option></select>
        {type !== 'ADD_VEHICLE' && <><label htmlFor="vehicle">Vehicle</label>
          <select id="vehicle" value={itemId} disabled={busy} onChange={event => setItemId(event.target.value)}>
            {version.vehicles.map((vehicle, index) => <option key={vehicle.itemId} value={vehicle.itemId}>Vehicle {index + 1} · {money(vehicle.sumInsured)}</option>)}
          </select></>}
        {!removing && <><label htmlFor="new-sum-insured">{type === 'ADD_VEHICLE' ? 'Vehicle sum insured' : 'New sum insured'} (NGN)</label>
          <input id="new-sum-insured" value={amount} onChange={event => setAmount(event.target.value)} inputMode="decimal"
            pattern="[0-9]{1,15}(\.[0-9]{1,2})?" required disabled={busy} /></>}
        <p className="field-help">The change applies to the remaining coverage period. The saved receipt shows the calculated charge or credit.</p>
      </>}
      {error && <div className="notice error" role="alert">{error}</div>}
      <div className="dialog-actions"><button type="button" className="secondary" disabled={busy} onClick={onClose}>Keep current coverage</button>
        <button type="submit" className={cancelling ? 'danger-button' : ''} disabled={busy || (!cancelling && !removing && !/[1-9]/.test(amount))}>
          {busy ? 'Submitting…' : cancelling ? 'Confirm cancellation' : 'Submit endorsement'}</button></div>
    </form>
  </dialog>;
}
