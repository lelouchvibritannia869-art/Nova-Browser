# Nova Browser Supabase setup

The migration in `migrations/20261218000000_nova_sync_state.sql` reconciles
the encrypted sync table, owner-scoped RLS policies, monotonic timestamp trigger
and `nova_upload_sync_bundle` RPC with the Android client contract.

## Security and sync behavior

- The API RPC is `SECURITY INVOKER`; it does not elevate caller privileges.
- Authenticated users can access only their own `nova_sync_state` row through
  the table's SELECT/INSERT/UPDATE/DELETE RLS policies.
- The RPC validates the `nova-encrypted-sync-bundle-v1` format and requires
  both encrypted `browser` and `vault` objects.
- The RPC locks the user's row, compares the expected `updated_at` value and
  returns `CLOUD_SYNC_CONFLICT` for stale or competing writes.
- A monotonic timestamp trigger guarantees that a successful update returns a
  new `updated_at` value, even when two writes occur within one clock tick.
- The migration does not alter the legacy `nova_encrypted_vault` table or its policies; it preserves the existing shared timestamp-trigger behavior.

## Apply the migration

The live Nova Browser project already contained ten historical Supabase
migrations and the sync table/RPC before this reconciliation migration was
added to the repository. Apply this migration only after reviewing the
existing migration history and confirming the target project.

After application, verify the table's RLS policies, the RPC's
`SECURITY INVOKER` status and grants, a first upload, a stale-timestamp
conflict, account isolation, and two-device restore using test accounts.

## Email OTP

Configure a real SMTP provider under Supabase Authentication settings and test
delivery to a real inbox. Keep SMTP passwords, service-role keys, and other
private credentials in Supabase's dashboard/secret store only; never add them
to this repository or the Android APK.

## Current verification state

The Supabase project was restored and is healthy. Migration version
`20261218112639` applied the checked-in reconciliation migration. The
`nova_sync_state` table, owner RLS policies, monotonic timestamp trigger,
SECURITY INVOKER RPC, function grants and hardened search path were verified.
Supabase security, performance and health advisors returned no findings.
Real-inbox OTP delivery and two-device end-to-end restore remain separate
acceptance gates; SMTP settings were not changed.
