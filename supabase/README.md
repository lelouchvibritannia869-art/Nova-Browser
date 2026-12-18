# Nova Browser Supabase setup

The migration in `migrations/20261218000000_nova_sync_state.sql` creates the
owner-scoped encrypted sync table and the `nova_upload_sync_bundle` RPC used by
`SupabaseSyncRepository`.

## Security model

- The public RPC is `SECURITY INVOKER` and is executable only by
  `authenticated`.
- Its write implementation lives in the non-exposed `nova_private` schema. It is
  `SECURITY DEFINER`, validates `auth.uid()`, writes only the caller's row,
  enforces the expected timestamp, and caps bundle size.
- Keep `nova_private` out of Supabase's exposed API schemas. The public table has
  RLS enabled, authenticated users can read only their own row, and direct
  table writes are revoked.

## Apply the migration

1. Restore or activate the intended Supabase project.
2. Review the SQL migration, then apply it through the project's SQL Editor or
   the Supabase CLI configured for that project.
3. Confirm that `nova_sync_state` has Row Level Security enabled and that an
   authenticated user can read only the row whose `user_id` matches
   `auth.uid()`.
4. Confirm that direct table writes are revoked and only authenticated users
   can execute `nova_upload_sync_bundle`.
5. Verify first upload, stale-timestamp conflict, account isolation, and
   two-device restore using test accounts.

The RPC returns an object containing `updated_at`, matching the Android
client. A first upload inserts only when no row exists. Later uploads update
only when the caller supplies the exact timestamp from its last download;
otherwise the RPC raises `CLOUD_SYNC_CONFLICT`.

## Email OTP

Configure a real SMTP provider under Supabase Authentication settings and test
delivery to a real inbox. Keep SMTP passwords, service-role keys, and other
private credentials in Supabase's dashboard/secret store only; never add them
to this repository or the Android APK.

## Current verification state

The connected Nova Browser Supabase project was inactive during the 2026-12-18
audit and its SMTP host setting was still a placeholder. The migration is
checked into source but has not yet been applied to the live project. OTP
delivery, deployed RLS/RPC behavior, and two-device sync therefore remain
external acceptance gates.
