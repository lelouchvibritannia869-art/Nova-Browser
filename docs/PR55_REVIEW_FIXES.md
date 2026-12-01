# Final candidate review fixes

This follow-up addresses the review findings on the Batch A–D / Phase 1–12 candidate.

- Automatic sync captures the starting account ID, aborts when the account or opt-in changes, checks cancellation before network writes, and uses account-bound transport methods.
- Browser-only merged snapshots are applied to local repositories after a successful remote merge/upload. Password-vault records remain manual-only. The active app is notified to reload persisted normal tabs. Tab persistence merges stale UI snapshots with already-imported tabs, while explicit user closes are recorded as deletions.
- The Gecko page reader no longer guesses the active tab. It routes only when exactly one tab matches the requested URL; ambiguous duplicate-URL tabs fail closed. The native extension port uses bounded reconnect, resets its retry budget only after a native readiness acknowledgement, and the native bridge resends pending requests after reconnection.
- AI requests are serialized per tab across Activity recreation. Clear-chat generations are process-scoped, and reply validation plus append run together on the UI thread.
- URL normalization accepts decomposed IDNs, encodes complete Unicode code points, rejects malformed surrogate sequences, and keeps legacy invalid history outside the visible-history budget.
- BrowserTabManager regression coverage is restored and Private/Guest tabs share a hard two-tab cap.
- Desktop search input is percent-encoded before being passed to QUrlQuery.
- The sync-state SQL migration revokes direct authenticated write grants and uses an ownership-checked security-definer RPC with a pinned search path. The migration also grants writes to `service_role`; those service-role writes remain privileged server-side access, not end-user access. Applying a new migration to an already deployed Supabase project is outside this code-only pass.

## Validation boundaries

Repository CI must still pass after this patch. BrowserStack execution, signed release packaging, SMTP/OTP delivery, Supabase migration deployment, and physical-device/two-device sync testing require their respective credentials or devices; this document does not claim those external checks have run.
