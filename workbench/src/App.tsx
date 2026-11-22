import { useCallback, useEffect, useState } from 'react';
import { auth, signIn, signOut } from './auth';
import { api, ApiError, date } from './api';
import type { PolicyRequest, Operation } from './api';
import { IssuePolicy } from './IssuePolicy';
import { PolicyDetail, Badge } from './PolicyDetail';
import { BusinessDateControl } from './BusinessDateControl';

/** Provides the local workbench shell and keeps the current policy in the page URL. */
export function App() {
  const authenticated = Boolean(auth.authenticated);
  return <div className="app-shell">
    <aside className="sidebar">
      <a className="brand" href="/" aria-label="IPECA home"><span className="brand-mark">I</span>IPECA</a>
      <p className="sidebar-caption">POLICY OPERATIONS</p>
      <a className="nav-item selected" href="/">Policies</a>
      <div className="sidebar-docs">
        <p className="sidebar-caption">API REFERENCE</p>
        <a className="nav-item" href="http://127.0.0.1:9080/docs" target="_blank" rel="noreferrer">Policy Transactions</a>
        <a className="nav-item" href="http://127.0.0.1:9081/docs" target="_blank" rel="noreferrer">Policy Accounting</a>
      </div>
      <div className="sidebar-footer"><span className="environment">Local environment</span>
        <p>Motor insurance · NGN</p></div>
    </aside>
    <div className="workspace">
      <header className="topbar"><span>Insurance policy operations</span>
        {authenticated && <div className="user-menu"><span>{auth.tokenParsed?.preferred_username || 'Signed in'}</span>
          <button className="text-button" onClick={() => void signOut()}>Sign out</button></div>}
      </header>
      {authenticated ? <Workbench /> : <main className="welcome">
        <p className="eyebrow">POLICY SERVICING & ACCOUNTING</p>
        <h1>Every policy change.<br />Every financial entry.</h1>
        <p className="welcome-copy">Issue, endorse, or cancel motor coverage and follow its premium from a policy operation to a balanced accounting journal.</p>
        <button onClick={() => void signIn()}>Sign in to the workbench</button>
        <div className="demo-login"><strong>Local demo sign-in</strong>
          <p>Username <code>ipeca-demo</code><br />Password <code>ipeca-local-demo</code></p>
          <p>For a separate workspace, use <code>ipeca-demo-2</code> with the same password.</p>
        </div>
        <div className="welcome-ledger"><div><span>Coverage</span><strong>Motor · Annual term</strong></div>
          <div><span>Rating</span><strong>5% illustrative rate</strong></div>
          <div><span>Posting</span><strong>Balanced debit & credit</strong></div></div>
      </main>}
    </div>
  </div>;
}

function Workbench() {
  const [operations, setOperations] = useState<Operation[]>([]);
  const [selected, setSelected] = useState(new URLSearchParams(window.location.search).get('policy'));
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState('');
  const [businessDate, setBusinessDate] = useState('');
  const [page, setPage] = useState(0);
  const [issuing, setIssuing] = useState(false);
  const [dialog, setDialog] = useState(false);
  const storageKey = 'ipeca:issue:' + auth.tokenParsed?.iss + ':' + auth.subject;
  const [attempt, setAttempt] = useState<PolicyRequest | null>(() => {
    try { return JSON.parse(sessionStorage.getItem(storageKey) || 'null'); } catch { return null; }
  });

  const select = useCallback((id: string) => {
    setSelected(id);
    window.history.replaceState(null, '', '/?policy=' + id);
  }, []);

  const load = useCallback(async () => {
    setLoading(true);
    setError('');
    try {
      const [items, calendar] = await Promise.all([
        api<Operation[]>(`policy/policies?limit=25&offset=${page * 25}`),
        api<{ date: string }>('policy/demo/business-date'),
      ]);
      setOperations(items);
      setBusinessDate(calendar.date);
    } catch (cause) {
      setError(cause instanceof Error ? cause.message : 'The policy list could not be loaded.');
    } finally { setLoading(false); }
  }, [page]);

  useEffect(() => { void load(); }, [load]);

  async function submit(request: PolicyRequest) {
    setIssuing(true);
    setError('');
    setAttempt(request);
    sessionStorage.setItem(storageKey, JSON.stringify(request));
    try {
      const operation = await api<Operation>(request.path || 'policy/policies', {
        method: 'POST', headers: { 'Idempotency-Key': request.key }, body: JSON.stringify(request.body),
      });
      sessionStorage.removeItem(storageKey);
      setAttempt(null);
      setDialog(false);
      setPage(0);
      select(operation.policyId);
      setOperations(previous => [operation, ...previous.filter(item => item.policyId !== operation.policyId)].slice(0, 25));
    } catch (cause) {
      if (cause instanceof ApiError && cause.status < 500) {
        sessionStorage.removeItem(storageKey);
        setAttempt(null);
      }
      if (!(cause instanceof ApiError && cause.status < 500)) setDialog(false);
      setError(cause instanceof Error ? cause.message : 'The submission could not be confirmed.');
    } finally { setIssuing(false); }
  }

  function update(operation: Operation) {
    setOperations(previous => previous.map(item => item.policyId === operation.policyId ? operation : item));
  }
  const operation = operations.find(item => item.policyId === selected);

  return <main className="main-content">
    <div className="page-heading"><div><p className="eyebrow">MOTOR PORTFOLIO</p><h1>Policies</h1>
      <p className="subtle">Coverage history and its financial consequences, in one place.</p></div>
      <button onClick={() => setDialog(true)} disabled={!businessDate || Boolean(attempt) || issuing}>Issue policy</button></div>
    <div className="context-bar"><BusinessDateControl value={businessDate} disabled={issuing || Boolean(attempt)}
      onChanged={value => setBusinessDate(value)} />
      <span>Product <strong>Annual motor</strong></span><span>Currency <strong>NGN</strong></span>
      <button className="text-button" onClick={() => void load()} disabled={loading || issuing}>Refresh</button></div>
    {error && <div className="notice error" role="alert">{error}</div>}
    {attempt && <div className="notice pending" role="status"><div><strong>Submission awaiting confirmation</strong>
      <p>Check the original request before submitting another change. Retrying uses the same request key.</p></div>
      <button disabled={issuing} onClick={() => void submit(attempt)}>{issuing ? 'Checking…' : 'Retry original request'}</button></div>}
    <section className="card portfolio"><div className="section-heading"><h2>Your policies</h2><span className="subtle">25 per page</span></div>
      <div className="table-scroll"><table><thead><tr><th>Policy reference</th><th>Latest effective date</th><th>Version</th><th>Operation status</th><th><span className="sr-only">Actions</span></th></tr></thead>
        <tbody>{operations.map(item => <tr key={item.policyId} className={selected === item.policyId ? 'active-row' : ''}>
          <td><button className="policy-reference" onClick={() => select(item.policyId)} title={item.policyId}>MTR-{item.policyId.slice(0, 8).toUpperCase()}</button></td>
          <td>{date(item.effectiveDate)}</td><td>{item.status === 'FINALIZED' ? item.candidateVersion : 'Pending v' + item.candidateVersion}</td>
          <td><Badge status={item.status} /></td><td><button className="text-button" onClick={() => select(item.policyId)}>Open</button></td>
        </tr>)}</tbody></table></div>
      {loading && operations.length === 0 && <p className="empty" role="status">Loading policies…</p>}
      {!loading && !error && operations.length === 0 && <div className="empty"><h3>{page === 0 ? 'Start with a motor policy' : 'No more policies'}</h3>
        <p>{page === 0 ? 'Issue coverage to see the policy receipt and its accounting entry here.' : 'Return to the previous page to browse existing coverage.'}</p></div>}
      <div className="pagination"><button className="secondary" disabled={page === 0 || loading} onClick={() => { setSelected(null); setPage(page - 1); }}>Previous</button>
        <span>Page {page + 1}</span><button className="secondary" disabled={operations.length < 25 || loading} onClick={() => { setSelected(null); setPage(page + 1); }}>Next</button></div>
    </section>
    {operation && <PolicyDetail operation={operation} onUpdated={update} businessDate={businessDate}
      onSubmit={submit} busy={issuing} blocked={Boolean(attempt)} requestError={error} />}
    {selected && !operation && !loading && <div className="notice">The selected policy is outside this page. Browse the list to open a policy.</div>}
    {dialog && <IssuePolicy error={error} businessDate={businessDate} busy={issuing} onClose={() => setDialog(false)} onSubmit={submit} />}
  </main>;
}
