-- Nova Browser encrypted sync state.
-- Apply only to the intended Supabase project after confirming its owner and environment.
-- Only the encrypted bundle is stored; recovery passphrases and plaintext browser/vault records
-- must never be uploaded. Keep the private schema out of the PostgREST exposed-schema list.

create table if not exists public.nova_sync_state (
    user_id uuid primary key references auth.users (id) on delete cascade,
    snapshot jsonb not null,
    created_at timestamptz not null default now(),
    updated_at timestamptz not null default clock_timestamp(),
    constraint nova_sync_state_snapshot_object
        check (jsonb_typeof(snapshot) = 'object')
);

alter table public.nova_sync_state enable row level security;

drop policy if exists nova_sync_state_owner_read on public.nova_sync_state;
create policy nova_sync_state_owner_read
    on public.nova_sync_state
    for select
    to authenticated
    using ((select auth.uid()) is not null and (select auth.uid()) = user_id);

revoke all on table public.nova_sync_state from PUBLIC, anon, authenticated;
grant select on table public.nova_sync_state to authenticated;

-- The implementation needs write privileges, so keep it in the non-exposed private schema.
-- The only API-visible entry point is a SECURITY INVOKER wrapper below.
create schema if not exists nova_private;
revoke all on schema nova_private from PUBLIC, anon, authenticated;
grant usage on schema nova_private to authenticated;

create or replace function nova_private.nova_upload_sync_bundle_impl(
    p_bundle jsonb,
    p_expected_updated_at timestamptz default null
)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $function$
declare
    v_user_id uuid := auth.uid();
    v_updated_at timestamptz;
begin
    if v_user_id is null then
        raise exception 'AUTH_REQUIRED' using errcode = '42501';
    end if;
    if p_bundle is null or jsonb_typeof(p_bundle) is distinct from 'object' then
        raise exception 'INVALID_SYNC_BUNDLE' using errcode = '22023';
    end if;
    if octet_length(p_bundle::text) > 10 * 1024 * 1024 then
        raise exception 'SYNC_BUNDLE_TOO_LARGE' using errcode = '22023';
    end if;

    if p_expected_updated_at is null then
        insert into public.nova_sync_state (user_id, snapshot, updated_at)
        values (v_user_id, p_bundle, clock_timestamp())
        on conflict (user_id) do nothing
        returning updated_at into v_updated_at;
        if v_updated_at is null then
            raise exception 'CLOUD_SYNC_CONFLICT' using errcode = 'P0001';
        end if;
    else
        update public.nova_sync_state
        set snapshot = p_bundle, updated_at = clock_timestamp()
        where user_id = v_user_id and updated_at = p_expected_updated_at
        returning updated_at into v_updated_at;
        if v_updated_at is null then
            raise exception 'CLOUD_SYNC_CONFLICT' using errcode = 'P0001';
        end if;
    end if;

    return jsonb_build_object('updated_at', v_updated_at);
end;
$function$;

revoke all on function nova_private.nova_upload_sync_bundle_impl(jsonb, timestamptz) from PUBLIC, anon, authenticated;
grant execute on function nova_private.nova_upload_sync_bundle_impl(jsonb, timestamptz) to authenticated;

create or replace function public.nova_upload_sync_bundle(
    p_bundle jsonb,
    p_expected_updated_at timestamptz default null
)
returns jsonb
language sql
security invoker
set search_path = ''
as $function$
    select nova_private.nova_upload_sync_bundle_impl(p_bundle, p_expected_updated_at);
$function$;

revoke all on function public.nova_upload_sync_bundle(jsonb, timestamptz) from PUBLIC, anon, authenticated;
grant execute on function public.nova_upload_sync_bundle(jsonb, timestamptz) to authenticated;

comment on table public.nova_sync_state is
    'One client-encrypted Nova Browser sync bundle per authenticated user.';
comment on function public.nova_upload_sync_bundle(jsonb, timestamptz) is
    'SECURITY INVOKER API wrapper for the owner-checked private sync upload.';
comment on function nova_private.nova_upload_sync_bundle_impl(jsonb, timestamptz) is
    'Non-exposed SECURITY DEFINER implementation; validates auth.uid and optimistic concurrency.';
