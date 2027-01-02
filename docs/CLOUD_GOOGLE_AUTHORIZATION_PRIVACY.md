# Google Cloud Authorization Privacy Decision

**Status:** P2 privacy review decision; account-wide Google consent revocation is intentionally deferred.

## What Gallery requests

The Cloud Model Picker requests two least-privilege read-only OAuth scopes:

- `https://www.googleapis.com/auth/cloud-platform.read-only` for API Keys Lookup/GetKey and Service Usage.
- `https://www.googleapis.com/auth/cloud-billing.readonly` for Cloud Billing `projects.getBillingInfo`.

The request is initiated only when the user taps **Verify Google Cloud billing**. Gallery verifies that both scopes were granted, then uses the returned short-lived access token in memory for read-only API Keys Lookup/GetKey, Cloud Billing, and Service Usage calls. It does not request the broader `cloud-platform` scope. Gallery does not persist the OAuth access token, refresh token, or Google account credentials in its own preferences, model cache, or Registry.

## Local evidence versus Google consent

Removing the Gemini API key clears Gallery's provider account-entitlement snapshot. It does **not** revoke the Google OAuth grant. The OAuth token is managed by Google Play services and is not stored by Gallery.

The current authorization flow does not persist or otherwise establish a stable Google account identity suitable for a targeted disconnect operation. The project number returned by API Keys Lookup identifies the API-key-owning Cloud project; it is not the signed-in Google account identity. LookupKey returns only the owning project and key resource name; Gallery separately calls GetKey to inspect API-target restrictions and requires the read-only `apikeys.keys.get` permission.

## Why account-wide revocation is deferred

Google Identity Services `AuthorizationClient.revokeAccess()` revokes all scopes previously granted to the current application for the selected user, not only the scope supplied to the request, and clears locally cached tokens. Gallery must not invoke that operation without a deliberate account-selection/identity design and a clear user confirmation explaining the app-wide scope impact.

Do not substitute `clearToken()` and label it “disconnect”: that operation clears a cached access token but does not revoke the user's consent.

## Follow-up required before implementing disconnect

1. Define a supported way to identify and select the Google account used for the authorization grant without relying on deprecated account-conversion APIs or broad account enumeration.
2. Explain in the UI that revocation affects every Google scope granted to Gallery for that account, not only Cloud billing verification.
3. Require explicit confirmation, call the official revoke API for the selected account, and report success/failure.
4. After successful revocation, clear any in-memory entitlement evidence and ensure subsequent verification requires consent again.
5. Add tests for cancellation, revoke success/failure, evidence clearing, and prevention of stale asynchronous verification restoring cleared evidence.

Until that work is implemented, **Remove key** clears Gallery's local Gemini credential and entitlement evidence. Users who need to revoke Google consent immediately can manage Gallery's third-party access from their Google Account security settings.

## Billing and authorization boundary

Project billing enabled, Generative Language API enabled, and API-key restrictions that allow Gemini establish project-level service configuration only. They do not grant Gallery permission to spend on the user's behalf. P3 must preserve a separate explicit paid-usage consent gate.
