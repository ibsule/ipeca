import { useEffect, useRef, useState } from 'react';
import type { FormEvent } from 'react';
import { date } from './api';
import type { PolicyRequest } from './api';

/** Collects coverage inputs. The API remains authoritative for the calculated premium. */
export function IssuePolicy({ businessDate, busy, error, onClose, onSubmit }: {
  businessDate: string; busy: boolean; error: string; onClose: () => void; onSubmit: (request: PolicyRequest) => Promise<void>;
}) {
  const dialog = useRef<HTMLDialogElement>(null);
  const [amount, setAmount] = useState('7300000.00');
  useEffect(() => { dialog.current?.showModal(); }, []);
  function submit(event: FormEvent) {
    event.preventDefault();
    void onSubmit({
      key: crypto.randomUUID(),
      path: 'policy/policies',
      body: { effectiveDate: businessDate, vehicles: [{ itemId: crypto.randomUUID(), sumInsured: amount }] },
    });
  }
  return <dialog ref={dialog} onCancel={event => { event.preventDefault(); if (!busy) onClose(); }} aria-labelledby="issue-title">
    <form onSubmit={submit}><div className="section-heading"><div><p className="eyebrow">NEW COVERAGE</p><h2 id="issue-title">Issue a motor policy</h2></div>
      <button type="button" className="text-button" disabled={busy} onClick={onClose}>Close</button></div>
      <p className="subtle">One vehicle, an annual term, and a complete premium posting history.</p>
      <div className="form-summary"><span>Effective date</span><strong>{date(businessDate)}</strong><span>Illustrative term rate</span><strong>5%</strong></div>
      <label htmlFor="sum-insured">Vehicle sum insured <span className="subtle">(NGN)</span></label>
      <input id="sum-insured" name="sumInsured" value={amount} onChange={event => setAmount(event.target.value)} required inputMode="decimal"
        pattern="[0-9]{1,15}(\.[0-9]{1,2})?" disabled={busy} autoFocus aria-describedby="amount-help" />
      <p id="amount-help" className="field-help">The amount of coverage requested for this vehicle. The sample value is ₦7,300,000.</p>
      {error && <div className="notice error" role="alert">{error}</div>}
      <div className="notice">The policy becomes final after Accounting records the premium.</div>
      <div className="dialog-actions"><button type="button" className="secondary" disabled={busy} onClick={onClose}>Cancel</button>
        <button type="submit" disabled={busy || !/[1-9]/.test(amount)}>{busy ? 'Submitting…' : 'Issue policy'}</button></div>
    </form>
  </dialog>;
}
