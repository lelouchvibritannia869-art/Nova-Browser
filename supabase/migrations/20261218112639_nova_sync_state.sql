-- Reconcile the Nova Browser encrypted sync schema with the Android client contract.
-- This is a forward-only, idempotent migration. It preserves the live RPC's bundle
-- format validation, row lock, optimistic concurrency and monotonic updated_at trigger.

create table if not exists public.nova_sync_state (
    user_id uuid primary key references auth.users (id) on delete cascade default auth.uid(),
    snapshot jsonb not null default '{}'::jsonb,
    updated_at timestamptz not null default now()
);

alter table public.nova_sync_state enable row level security;
alter table public.nova_sync_state alter column user_id set default auth.uid();
alter table public.nova_sync_state alter column snapshot set default '{}'::jsonb;
alter table public.nova_sync_state alter column updated_at set default now();

drop policy if exists "Users read their own Nova sync state" on public.nova_sync_state;
create policy "Users read their own Nova sync state"
    on public.nova_sync_state for select to authenticated
    using ((select auth.uid()) = user_id);

drop policy if exists "Users create their own Nova sync state" on public.nova_sync_state;
create policy "Users create their own Nova sync state"
    on public.nova_sync_state for insert to authenticated
    with check ((select auth.uid()) = user_id);

drop policy if exists "Users update their own Nova sync state" on public.nova_sync_state;
create policy "Users update their own Nova sync state"
    on public.nova_sync_state for update to authenticated
    using ((select auth.uid()) = user_id)
    with check ((select auth.uid()) = user_id);

drop policy if exists "Users delete their own Nova sync state" on public.nova_sync_state;
create policy "Users delete their own Nova sync state"
    on public.nova_sync_state for delete to authenticated
    using ((select auth.uid()) = user_id);

revoke all on table public.nova_sync_state from PUBLIC, anon, authenticated;
grant select, insert, update, delete on table public.nova_sync_state to authenticated;

create or replace function public.nova_touch_updated_at()
returns trigger
language plpgsql
security invoker
set search_path = ''
as $function$
begin
    new.updated_at = greatest(
        pg_catalog.clock_timestamp(),
        old.updated_at + interval '1 microsecond'
    );
    return new;
end;
$function$;

revoke all on function public.nova_touch_updated_at() from PUBLIC, anon, authenticated;
grant execute on function public.nova_touch_updated_at() to authenticated, service_role;

drop trigger if exists nova_sync_state_touch_updated_at on public.nova_sync_state;
create trigger nova_sync_state_touch_updated_at
    before update on public.nova_sync_state
    for each row execute function public.nova_touch_updated_at();

create or replace function public.nova_upload_sync_bundle(
    p_bundle jsonb,
    p_expected_updated_at timestamptz default null
)
returns jsonb
language plpgsql
security invoker
set search_path = ''
as $function$
declare
    v_user_id uuid := auth.uid();
    v_current_updated_at timestamptz;
    v_new_updated_at timestamptz;
begin
    if v_user_id is null then
        raise exception 'AUTH_REQUIRED' using errcode = '42501';
    end if;

    if p_bundle is null
       or p_bundle->>'format' is distinct from 'nova-encrypted-sync-bundle-v1'
       or pg_catalog.jsonb_typeof(p_bundle->'browser') is distinct from 'object'
       or pg_catalog.jsonb_typeof(p_bundle->'vault') is distinct from 'object' then
        raise exception 'SYNC_BUNDLE_INVALID' using errcode = '22023';
    end if;

    select updated_at
      into v_current_updated_at
      from public.nova_sync_state
     where user_id = v_user_id
     for update;

    if not found then
        if p_expected_updated_at is not null then
            raise exception 'CLOUD_SYNC_CONFLICT' using errcode = 'P0001';
        end if;

        insert into public.nova_sync_state (user_id, snapshot)
        values (v_user_id, p_bundle)
        on conflict (user_id) do nothing
        returning updated_at into v_new_updated_at;

        if not found then
            raise exception 'CLOUD_SYNC_CONFLICT' using errcode = 'P0001';
        end if;
    else
        if v_current_updated_at is distinct from p_expected_updated_at then
            raise exception 'CLOUD_SYNC_CONFLICT' using errcode = 'P0001';
        end if;

        update public.nova_sync_state
           set snapshot = p_bundle
         where user_id = v_user_id
           and updated_at = v_current_updated_at
        returning updated_at into v_new_updated_at;

        if not found then
            raise exception 'CLOUD_SYNC_CONFLICT' using errcode = 'P0001';
        end if;
    end if;

    return pg_catalog.jsonb_build_object('updated_at', v_new_updated_at);
end;
$function$;

revoke all on function public.nova_upload_sync_bundle(jsonb, timestamptz) from PUBLIC, anon, authenticated;
grant execute on function public.nova_upload_sync_bundle(jsonb, timestamptz) to authenticated, service_role;

comment on table public.nova_sync_state is
    'One client-encrypted Nova Browser sync bundle per authenticated user.';
comment on function public.nova_upload_sync_bundle(jsonb, timestamptz) is
    'Owner-scoped SECURITY INVOKER upload with bundle validation and optimistic concurrency.';
