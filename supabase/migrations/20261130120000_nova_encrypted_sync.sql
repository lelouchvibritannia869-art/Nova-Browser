begin;

create table if not exists public.nova_sync_state (
    user_id uuid primary key default auth.uid() not null,
    snapshot jsonb not null default '{}'::jsonb,
    updated_at timestamptz not null default now()
);

create table if not exists public.nova_encrypted_vault (
    user_id uuid primary key default auth.uid() not null,
    payload jsonb not null,
    updated_at timestamptz not null default now()
);

alter table public.nova_sync_state enable row level security;
alter table public.nova_encrypted_vault enable row level security;

revoke insert, update, delete on table public.nova_sync_state from authenticated;
grant select on table public.nova_sync_state to authenticated;
grant select, insert, update, delete on table public.nova_sync_state to service_role;
grant select, insert, update, delete on table public.nova_encrypted_vault to authenticated, service_role;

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

drop policy if exists nova_vault_select_own on public.nova_encrypted_vault;
create policy nova_vault_select_own on public.nova_encrypted_vault for select to authenticated
    using ((select auth.uid()) = user_id);

drop policy if exists nova_vault_insert_own on public.nova_encrypted_vault;
create policy nova_vault_insert_own on public.nova_encrypted_vault for insert to authenticated
    with check ((select auth.uid()) = user_id);

drop policy if exists nova_vault_update_own on public.nova_encrypted_vault;
create policy nova_vault_update_own on public.nova_encrypted_vault for update to authenticated
    using ((select auth.uid()) = user_id)
    with check ((select auth.uid()) = user_id);

drop policy if exists nova_vault_delete_own on public.nova_encrypted_vault;
create policy nova_vault_delete_own on public.nova_encrypted_vault for delete to authenticated
    using ((select auth.uid()) = user_id);

create or replace function public.nova_touch_updated_at()
returns trigger
language plpgsql
set search_path = pg_catalog, public
as $$
begin
    new.updated_at := greatest(clock_timestamp(), old.updated_at + interval '1 microsecond');
    return new;
end;
$$;

drop trigger if exists nova_sync_state_touch_updated_at on public.nova_sync_state;
create trigger nova_sync_state_touch_updated_at
    before update on public.nova_sync_state
    for each row execute function public.nova_touch_updated_at();

drop trigger if exists nova_encrypted_vault_touch_updated_at on public.nova_encrypted_vault;
create trigger nova_encrypted_vault_touch_updated_at
    before update on public.nova_encrypted_vault
    for each row execute function public.nova_touch_updated_at();

create or replace function public.nova_upload_sync_bundle(
    p_bundle jsonb,
    p_expected_updated_at timestamptz
)
returns jsonb
language plpgsql
security definer
set search_path = pg_catalog, public
set row_security = off
as $$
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
       or jsonb_typeof(p_bundle->'browser') is distinct from 'object'
       or jsonb_typeof(p_bundle->'vault') is distinct from 'object' then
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

    return jsonb_build_object('updated_at', v_new_updated_at);
end;
$$;

revoke all on function public.nova_upload_sync_bundle(jsonb, timestamptz) from public, anon;
grant execute on function public.nova_upload_sync_bundle(jsonb, timestamptz) to authenticated, service_role;

commit;
