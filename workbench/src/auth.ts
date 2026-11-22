import Keycloak from 'keycloak-js';

/** Keeps browser credentials in memory and refreshes them before API requests. */
export const auth = new Keycloak({
  url: 'http://127.0.0.1:8180',
  realm: 'ipeca',
  clientId: 'ipeca-workbench',
});

export function initializeAuth() {
  return auth.init({
    onLoad: 'check-sso',
    pkceMethod: 'S256',
    checkLoginIframe: false,
  });
}

export function signIn() {
  return auth.login({ redirectUri: window.location.origin + '/' });
}

export function signOut() {
  return auth.logout({ redirectUri: window.location.origin + '/' });
}
