import { initializeApp } from 'firebase/app';
import {
  GoogleAuthProvider,
  getAuth,
  signInWithPopup,
  signOut,
  type User,
} from 'firebase/auth';
import { getFirestore } from 'firebase/firestore';
import firebaseConfig from '../../firebase-applet-config.json';

function resolveAuthDomain(): string {
  if (typeof window !== 'undefined') {
    const { protocol, hostname, host } = window.location;
    // Use first-party Cloud Run domain when served over HTTPS (proxied via /__/auth/*)
    // so Google Sign-In displays the MoodFlow app domain instead of the raw firebaseapp.com project ID
    if (
      protocol === 'https:' &&
      (hostname.endsWith('.run.app') || hostname.endsWith('.cloud.run'))
    ) {
      return host;
    }
  }
  return firebaseConfig.authDomain;
}

const app = initializeApp({
  ...firebaseConfig,
  authDomain: resolveAuthDomain(),
});

export const db = getFirestore(app, firebaseConfig.firestoreDatabaseId);
export const auth = getAuth(app);

export const OperationType = {
  CREATE: 'create',
  UPDATE: 'update',
  DELETE: 'delete',
  LIST: 'list',
  GET: 'get',
  WRITE: 'write',
} as const;

export type OperationType = (typeof OperationType)[keyof typeof OperationType];

export interface FirestoreErrorInfo {
  error: string;
  operationType: OperationType;
  path: string | null;
  authInfo: {
    userId?: string | null;
    email?: string | null;
    emailVerified?: boolean | null;
    isAnonymous?: boolean | null;
    tenantId?: string | null;
    providerInfo?: { providerId?: string | null; email?: string | null }[];
  };
}

export function handleFirestoreError(
  error: unknown,
  operationType: OperationType,
  path: string | null,
): never {
  const u = auth.currentUser;
  const errInfo: FirestoreErrorInfo = {
    error: error instanceof Error ? error.message : String(error),
    operationType,
    path,
    authInfo: {
      userId: u?.uid,
      email: u?.email,
      emailVerified: u?.emailVerified,
      isAnonymous: u?.isAnonymous,
      tenantId: u?.tenantId,
      providerInfo:
        u?.providerData?.map((p) => ({
          providerId: p.providerId,
          email: p.email,
        })) || [],
    },
  };
  console.error('Firestore Error: ', JSON.stringify(errInfo));
  throw new Error(JSON.stringify(errInfo));
}

export interface SignInOutcome {
  user: User | null;
  cancelled?: boolean;
  needsExternalBrowser?: boolean;
  standaloneUrl?: string;
  message?: string;
}

export function getStandaloneUrl(): string {
  const url = new URL(window.location.href);
  if (url.hostname === '127.0.0.1') {
    url.hostname = 'localhost';
  }
  return url.toString();
}

export function isEmbeddedPreview(): boolean {
  try {
    return window.self !== window.top;
  } catch {
    return true;
  }
}

/**
 * Signs in using GoogleAuthProvider + signInWithPopup only.
 * - Silently ignores user-initiated popup closure (no false error banners).
 * - Only suggests opening in an external browser tab when actually inside an embedded iframe.
 */
export async function signInWithGoogle(): Promise<SignInOutcome> {
  const standaloneUrl = new URL(window.location.href);
  if (standaloneUrl.hostname === '127.0.0.1') {
    standaloneUrl.hostname = 'localhost';
    window.location.replace(standaloneUrl.toString());
    return { user: null, cancelled: true };
  }

  if (auth.currentUser) {
    return { user: auth.currentUser };
  }

  try {
    const provider = new GoogleAuthProvider();
    provider.setCustomParameters({ prompt: 'select_account' });
    const result = await signInWithPopup(auth, provider);
    return { user: result.user };
  } catch (err: unknown) {
    const code =
      typeof err === 'object' && err !== null && 'code' in err
        ? String((err as { code?: unknown }).code)
        : '';

    // Closing the Google window is a normal user choice, never an error
    if (
      code === 'auth/popup-closed-by-user' ||
      code === 'auth/cancelled-popup-request'
    ) {
      return { user: null, cancelled: true };
    }

    const embedded = isEmbeddedPreview();

    if (embedded) {
      return {
        user: null,
        needsExternalBrowser: true,
        standaloneUrl: standaloneUrl.toString(),
        message:
          'Google Sign-In cannot open inside an embedded preview frame. Open Pond Weather in a full browser tab to enable Cloud Sync.',
      };
    }

    if (code === 'auth/popup-blocked') {
      return {
        user: null,
        message:
          'Your browser blocked the Google Sign-In pop-up. Allow pop-ups for this site if you want to turn on Cloud Sync—your entries still save locally in this browser.',
      };
    }

    if (code === 'auth/unauthorized-domain') {
      return {
        user: null,
        message:
          'Sign-in domain is still finishing setup—wait about a minute and reload. Your entries continue saving locally in this browser.',
      };
    }

    return {
      user: null,
      message:
        'Could not connect Google Cloud Sync right now. Your entries are still safely saved in this browser.',
    };
  }
}

export async function signOutObserver(): Promise<void> {
  await signOut(auth);
}
