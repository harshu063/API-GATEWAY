# Browser session boundary for the operations console

Status: accepted for local development; production session storage pending.

## Context

The Vite operations console must call catalog APIs without keeping bearer or refresh tokens in JavaScript storage. Existing `/api/v1/**` routes are OAuth2 resource-server routes for bearer-token clients. The browser needs sign-in, CSRF protection, and a same-origin API boundary.

## Decision

The Gateway is the browser BFF. It is a confidential OIDC client using authorization code plus PKCE. AuthenticationService owns user credentials and issues `catalog.read` access tokens. Gateway holds authorized clients server-side, uses a Secure/HttpOnly/SameSite=Lax session cookie, exposes a no-store session check, and relays the access token only on `/bff/catalog/products`. The frontend never reads an OAuth token. Browser routes are opt-in and isolated from the existing bearer-token API security chain.

The browser registration is reconciled at AuthenticationService startup without changing an existing secret. Local HTTP may explicitly turn off Secure cookies; production must not.

## Consequences and follow-up

- One Gateway instance with in-memory sessions is suitable for local development, not production scale. Add a shared server-side session and authorized-client store (for example Redis), key rotation, and logout/session expiry verification before multi-instance deployment.
- Browser authorization must remain scoped to the routes it needs; admin mutations require separate scopes and CSRF-aware APIs.
- Tests cover PKCE redirect, session/CSRF, scope enforcement, logout, and catalog token relay against a stub. A live AuthenticationService → Gateway → catalog browser journey is still a separate release gate.
