-- =====================================================================
-- Meu Loop TV — 002: sequências (vários vídeos em loop) e menos tráfego
-- Pode ser executado de novo sem perder dados.
-- =====================================================================

create table if not exists public.playlists (
  id          uuid primary key default gen_random_uuid(),
  family_id   uuid not null default public.my_family_id()
                references public.families(id) on delete cascade,
  title       text not null default '',
  video_ids   uuid[] not null default '{}',
  visible     boolean not null default true,
  position    int not null default 0,
  created_by  uuid default auth.uid() references auth.users(id) on delete set null,
  updated_by  uuid default auth.uid() references auth.users(id) on delete set null,
  created_at  timestamptz not null default now(),
  updated_at  timestamptz not null default now(),
  constraint playlists_size check (cardinality(video_ids) between 1 and 50)
);
create index if not exists playlists_family_idx on public.playlists(family_id);

drop trigger if exists playlists_touch on public.playlists;
create trigger playlists_touch before update on public.playlists
  for each row execute function public._touch_video();

alter table public.playlists enable row level security;

drop policy if exists "sequencias: ler" on public.playlists;
create policy "sequencias: ler" on public.playlists
  for select to authenticated using (family_id = public.my_family_id());
drop policy if exists "sequencias: incluir" on public.playlists;
create policy "sequencias: incluir" on public.playlists
  for insert to authenticated with check (family_id = public.my_family_id());
drop policy if exists "sequencias: alterar" on public.playlists;
create policy "sequencias: alterar" on public.playlists
  for update to authenticated
  using (family_id = public.my_family_id()) with check (family_id = public.my_family_id());
drop policy if exists "sequencias: excluir" on public.playlists;
create policy "sequencias: excluir" on public.playlists
  for delete to authenticated using (family_id = public.my_family_id());

revoke all on public.playlists from anon, authenticated;
grant select, insert, update, delete on public.playlists to authenticated;

-- Comando novo: tocar uma sequência.
alter table public.tv_commands add column if not exists playlist_id uuid
  references public.playlists(id) on delete cascade;
alter table public.tv_commands drop constraint if exists tv_commands_command_check;
alter table public.tv_commands add constraint tv_commands_command_check
  check (command in ('PLAY_VIDEO', 'PLAY_PLAYLIST', 'PAUSE', 'RESUME', 'RESTART', 'STOP', 'RELOAD_LIBRARY'));
grant insert (playlist_id) on public.tv_commands to authenticated;

-- tv_poll: entrega também o playlist_id e grava "visto por último" no máximo 1x/minuto
-- (antes era a cada 3 s, o que fazia os celulares redesenharem a tela sem parar).
create or replace function public.tv_poll()
returns jsonb
language plpgsql security definer
set search_path = public
as $$
declare
  v_family uuid;
  v_name text;
  v_tv_name text;
  v_commands jsonb;
begin
  if auth.uid() is null then
    raise exception 'Sessão inválida.';
  end if;
  select m.family_id, f.name, m.display_name into v_family, v_name, v_tv_name
    from public.members m join public.families f on f.id = m.family_id
   where m.user_id = auth.uid();
  if v_family is null then
    return jsonb_build_object('paired', false);
  end if;

  update public.members set last_seen = now()
   where user_id = auth.uid() and (last_seen is null or last_seen < now() - interval '1 minute');

  with picked as (
    update public.tv_commands c
       set done_at = now()
     where c.family_id = v_family
       and c.done_at is null
       and (c.tv_id is null or c.tv_id = auth.uid())
       and c.created_at > now() - interval '2 minutes'
    returning c.id, c.command, c.video_id, c.playlist_id, c.created_at
  )
  select coalesce(jsonb_agg(jsonb_build_object('id', id, 'command', command, 'video_id', video_id,
                                               'playlist_id', playlist_id)
                            order by created_at), '[]'::jsonb)
    into v_commands
    from picked;

  return jsonb_build_object('paired', true, 'family_name', v_name, 'tv_name', v_tv_name,
                            'commands', v_commands);
end
$$;
revoke execute on function public.tv_poll() from public, anon;
grant execute on function public.tv_poll() to authenticated;

-- Tempo real: sequências entram; membros saem (mudam raramente e geravam eventos à toa).
do $$
begin
  if exists (select 1 from pg_publication where pubname = 'supabase_realtime') then
    begin
      alter publication supabase_realtime add table public.playlists;
    exception when duplicate_object then null;
    end;
    begin
      alter publication supabase_realtime drop table public.members;
    exception when undefined_object then null;
    end;
  end if;
end
$$;
