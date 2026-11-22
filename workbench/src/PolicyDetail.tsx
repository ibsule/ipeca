import { useEffect, useRef, useState } from 'react';
import { api, ApiError, date, money } from './api';
import type { Journal, Operation, PolicyHistory, Statement } from './api';
export function Badge({ status }: { status: Operation['status'] }) {
  const labels = { FINALIZED: 'Finalized', PENDING_ACCOUNTING: 'Awaiting accounting', REQUIRES_REVIEW: 'Needs review' };
  return <span className={'badge ' + status.toLowerCase()}>{labels[status]}</span>;
}

/** Reconciles a saved operation with policy history and the independently posted statement. */
export function PolicyDetail({ operation, onUpdated }: { operation: Operation; onUpdated: (item: Operation) => void }) {
  const [history, setHistory] = useState<PolicyHistory | null>(null);
  const [statement, setStatement] = useState<Statement | null>(null);
  const [error, setError] = useState('');
  const [refresh, setRefresh] = useState(0);
  const [pollError, setPollError] = useState('');
  const [journal, setJournal] = useState<Journal | null>(null);
  const [openingJournal, setOpeningJournal] = useState(false);
  const updated = useRef(onUpdated);
  updated.current = onUpdated;

  useEffect(() => {
    let cancelled = false;
    setHistory(null); setStatement(null); setError(''); setJournal(null);
    async function load() {
      const [policy, ledger] = await Promise.allSettled([
        api<PolicyHistory>('policy/policies/' + operation.policyId),
        api<Statement>('accounting/policies/' + operation.policyId + '/statement'),
      ]);
      if (cancelled) return;
      if (policy.status === 'fulfilled') setHistory(policy.value);
      else setError('Policy history could not be loaded. Refresh to try again.');
      if (ledger.status === 'fulfilled') setStatement(ledger.value);
      else if (!(ledger.reason instanceof ApiError && ledger.reason.status === 404)) {
        setError('Accounting is unavailable. The operation and its posting can be checked again.');
      }
    }
    void load();
    return () => { cancelled = true; };
  }, [operation.policyId, operation.status, refresh]);

  useEffect(() => {
    if (operation.status !== 'PENDING_ACCOUNTING') return;
    let cancelled = false;
    let timer: ReturnType<typeof setTimeout>;
    setPollError('');
    async function poll() {
      try {
        const current = await api<Operation>('policy/operations/' + operation.operationId);
        if (cancelled) return;
        setPollError('');
        updated.current(current);
        if (current.status === 'PENDING_ACCOUNTING') timer = setTimeout(poll, 2000);
      } catch {
        if (!cancelled) {
          setPollError('Connection interrupted. Checking the saved operation again shortly.');
          timer = setTimeout(poll, 5000);
        }
      }
    }
    timer = setTimeout(poll, 1000);
    return () => { cancelled = true; clearTimeout(timer); };
  }, [operation.operationId, operation.status]);

  async function openJournal(id: string) {
    setOpeningJournal(true); setError('');
    try { setJournal(await api<Journal>('accounting/journals/' + id)); }
    catch { setError('The journal could not be loaded. Try opening the entry again.'); }
    finally { setOpeningJournal(false); }
  }
  const current = history?.versions.at(-1);
  return <section className="policy-detail" aria-label="Selected policy">
    <div className="section-heading"><div><p className="eyebrow">POLICY DETAIL</p><h2>MTR-{operation.policyId.slice(0, 8).toUpperCase()}</h2></div>
      <button className="text-button" onClick={() => setRefresh(refresh + 1)}>Refresh details</button></div>
    {operation.status === 'PENDING_ACCOUNTING' && <div className="notice pending" role="status"><strong>Waiting for Accounting</strong>
      <p>The saved change is awaiting its posting result. This view checks for updates automatically.</p></div>}
    {operation.status === 'REQUIRES_REVIEW' && <div className="notice error" role="alert">Accounting rejected the posting. This operation requires review before another policy change can proceed.</div>}
    {pollError && <p role="status" className="subtle">{pollError}</p>}
    {error && <div className="notice error" role="alert">{error}</div>}
    <div className="detail-grid"><section className="card coverage"><h3>Coverage</h3>
      <dl><dt>Policy version</dt><dd>{history?.authoritativeVersion ?? 'Awaiting issuance'}</dd>
        <dt>Operation status</dt><dd><Badge status={operation.status} /></dd>
        <dt>Coverage begins</dt><dd>{current ? date(current.termStart) : date(operation.effectiveDate)}</dd>
        <dt>Original expiry</dt><dd>{current ? date(current.originalExpiry) : 'Available after finalization'}</dd>
        {current?.vehicles.map((vehicle, index) => <div className="vehicle" key={vehicle.itemId}><dt>Vehicle {index + 1} · sum insured</dt><dd>{money(vehicle.sumInsured)}</dd></div>)}
      </dl><details><summary>Full references</summary><p className="reference">Policy {operation.policyId}</p><p className="reference">Operation {operation.operationId}</p></details>
    </section>
    <section className="card balance"><h3>Amount receivable</h3><p className="balance-amount">{statement ? money(statement.balance) : '—'}</p>
      <p className="subtle">Net charges and credits recorded against this policy.</p>
      <div className="balance-foot"><span>Latest adjustment</span><strong>{money(operation.adjustment)}</strong></div>
    </section></div>
    <section className="card"><div className="section-heading"><h3>Accounting statement</h3><span className="subtle">NGN</span></div>
      <div className="table-scroll"><table><thead><tr><th>Effective date</th><th>Entry</th><th className="number">Amount</th><th><span className="sr-only">Journal</span></th></tr></thead>
        <tbody>{statement?.entries.map(entry => <tr key={entry.operationId}><td>{date(entry.effectiveDate)}</td>
          <td>{entry.correction ? 'Correction' : entry.adjustment.startsWith('-') ? 'Premium credit' : 'Premium charge'}</td>
          <td className="number">{money(entry.adjustment)}</td><td><button className="text-button" disabled={openingJournal} onClick={() => void openJournal(entry.operationId)}>View journal</button></td></tr>)}</tbody></table></div>
      {!statement && <p className="empty">{operation.status === 'FINALIZED' ? 'Refresh details to check the statement.' : 'The statement will appear once the premium is posted.'}</p>}
    </section>
    {journal && <JournalDialog journal={journal} onClose={() => setJournal(null)} />}
  </section>;
}

function JournalDialog({ journal, onClose }: { journal: Journal; onClose: () => void }) {
  const ref = useRef<HTMLDialogElement>(null);
  useEffect(() => { ref.current?.showModal(); }, []);
  return <dialog ref={ref} onCancel={event => { event.preventDefault(); onClose(); }} aria-labelledby="journal-title">
    <div className="section-heading"><h2 id="journal-title">Journal entry</h2><button className="text-button" onClick={onClose}>Close</button></div>
    <p className="subtle">Effective {date(journal.receipt.effectiveDate)}</p>
    <div className="table-scroll"><table><thead><tr><th>Account</th><th>Side</th><th className="number">Amount</th></tr></thead>
      <tbody>{journal.lines.map(line => <tr key={line.account + line.side}><td>{line.account.replaceAll('_', ' ')}</td><td>{line.side}</td><td className="number">{money(line.amount)}</td></tr>)}</tbody></table></div>
    {journal.lines.length === 0 && <p>This zero-value adjustment has a posting receipt and no journal lines.</p>}
    <p className="reference">Operation {journal.receipt.operationId}</p>
  </dialog>;
}
