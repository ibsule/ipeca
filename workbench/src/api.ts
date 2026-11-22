import { auth } from './auth';

export interface Operation {
  operationId: string;
  policyId: string;
  candidateVersion: number;
  status: 'PENDING_ACCOUNTING' | 'FINALIZED' | 'REQUIRES_REVIEW';
  effectiveDate: string;
  acceptedAt: string;
  adjustment: string;
  currency: string;
}

export interface PolicyVersion {
  version: number;
  operationType: string;
  effectiveDate: string;
  termStart: string;
  originalExpiry: string;
  vehicles: { itemId: string; sumInsured: string }[];
}

export interface PolicyHistory {
  policyId: string;
  authoritativeVersion: number | null;
  pending: boolean;
  versions: PolicyVersion[];
}

export interface Receipt {
  operationId: string;
  policyId: string;
  effectiveDate: string;
  postedAt: string;
  adjustment: string;
  currency: string;
  correction: { reason: string } | null;
}

export interface Statement {
  policyId: string;
  balance: string;
  entries: Receipt[];
}

export interface Journal {
  receipt: Receipt;
  lines: { account: string; side: string; amount: string }[];
}

/** Saved verbatim for retries, including the policy version and effective date originally submitted. */
export interface PolicyRequest {
  key: string;
  path?: string;
  body: Record<string, unknown>;
}

/** Preserves the HTTP status so callers can distinguish rejected writes from uncertain delivery. */
export class ApiError extends Error {
  constructor(public status: number, message: string) {
    super(message);
  }
}

/** Applies the same timeout to reads and writes. An uncertain write is retried with its saved key. */
export async function api<T>(path: string, init?: RequestInit): Promise<T> {
  try {
    await auth.updateToken(30);
  } catch {
    throw new Error('The session has expired. Sign out and sign in again.');
  }
  const response = await fetch('/api/' + path, {
    ...init,
    signal: AbortSignal.timeout(15000),
    headers: {
      ...init?.headers,
      'Content-Type': 'application/json',
      Authorization: 'Bearer ' + auth.token,
    },
  });
  if (!response.ok) {
    const problem = await response.json().catch(() => null);
    const tokenReason = response.headers.get('WWW-Authenticate')?.match(/error_description="([^"]+)"/)?.[1];
    const message = response.status === 401
      ? 'Sign-in was rejected. ' + (tokenReason || 'Sign out and sign in again.')
      : `The request failed (${response.status}).`;
    throw new ApiError(response.status, problem?.detail || message);
  }
  if (response.status === 204) return undefined as T;
  return response.json();
}

/** Formats decimal-string amounts with integer arithmetic, preserving kobo exactly. */
export function money(value: string) {
  const negative = value.startsWith('-');
  const [whole, fraction = ''] = value.replace(/^-/, '').split('.');
  const grouped = BigInt(whole).toLocaleString('en-NG');
  return `${negative ? '−' : ''}₦${grouped}.${fraction.padEnd(2, '0')}`;
}

export function date(value: string) {
  return new Intl.DateTimeFormat('en-GB', {
    day: 'numeric', month: 'short', year: 'numeric', timeZone: 'UTC',
  }).format(new Date(value + 'T00:00:00Z'));
}
