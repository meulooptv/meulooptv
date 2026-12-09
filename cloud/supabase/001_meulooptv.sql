-- =====================================================================
-- Meu Loop TV — banco de dados na nuvem (Supabase / PostgreSQL)
--
-- Uma família compartilha UMA lista de vídeos. Celulares e TVs entram
-- na família por login anônimo do Supabase + código:
--   * celular: código de convite da família (10 caracteres);
--   * TV: código de 6 dígitos mostrado na tela, digitado num celular
--     que já é da família.
-- Toda leitura/escrita passa por Row Level Security (RLS).
--
-- Pré-requisito no painel do Supabase:
--   Authentication → Sign In / Providers → "Allow anonymous sign-ins" = ligado.
-- =====================================================================

create extension if not exists pgcrypto with schema extensions;

-- ---------------------------------------------------------------- tabelas

create table if not exists public.families (
  id          uuid primary key default gen_random_uuid(),
  name        text not null default 'Família',
  join_code   text not null unique,
  created_at  timestamptz not null default now()
);

create table if not exists public.members (
  user_id       uuid primary key references auth.users(id) on delete cascade,
  family_id     uuid not null references public.families(id) on delete cascade,
  display_name  text not null default '',
  kind          text not null default 'phone' check (kind in ('phone', 'tv')),
  is_admin      boolean not null default false,
  created_at    timestamptz not null default now(),
  last_seen     timestamptz
);
create index if not exists members_family_idx on public.members(family_id);

-- Função auxiliar: família de quem está chamando (null = ainda não entrou).
create or replace function public.my_family_id()
returns uuid
language sql stable security definer
set search_path = public
as $$
  select family_id from public.members where user_id = auth.uid()
$$;

create or replace function public.i_am_admin()
returns boolean
language sql stable security definer
set search_path = public
as $$
  select coalesce((select is_admin from public.members where user_id = auth.uid()), false)
$$;

create table if not exists public.videos (
  id             uuid primary key default gen_random_uuid(),
  family_id      uuid not null default public.my_family_id()
                   references public.families(id) on delete cascade,
  youtube_id     text not null check (youtube_id ~ '^[A-Za-z0-9_-]{11}$'),
  title          text not null default '',
  start_ms       bigint not null default 0 check (start_ms >= 0),
  end_ms         bigint check (end_ms is null or end_ms > start_ms),
  mode           text not null default 'SEGMENT_INFINITE'
                   check (mode in ('SEGMENT_INFINITE', 'FULL_VIDEO_INFINITE', 'REPEAT_COUNT', 'PLAY_ONCE')),
  repeat_count   int not null default 1 check (repeat_count between 1 and 999),
  engine         text not null default 'OFFICIAL' check (engine in ('OFFICIAL', 'EMBEDDED')),
  category       text not null default '',
  favorite       boolean not null default false,
  visible        boolean not null default true,     -- aparece para a criança na TV
  position       int not null default 0,
  created_by     uuid default auth.uid() references auth.users(id) on delete set null,
  updated_by     uuid default auth.uid() references auth.users(id) on delete set null,
  created_at     timestamptz not null default now(),
  updated_at     timestamptz not null default now()
);
create index if not exists videos_family_idx on public.videos(family_id);

create table if not exists public.tv_commands (
  id          bigint generated always as identity primary key,
  family_id   uuid not null default public.my_family_id()
                references public.families(id) on delete cascade,
  tv_id       uuid references auth.users(id) on delete cascade,   -- null = qualquer TV da família
  command     text not null check (command in ('PLAY_VIDEO', 'PAUSE', 'RESUME', 'RESTART', 'STOP', 'RELOAD_LIBRARY')),
  video_id    uuid references public.videos(id) on delete cascade,
  created_by  uuid default auth.uid() references auth.users(id) on delete set null,
  created_at  timestamptz not null default now(),
  done_at     timestamptz
);
create index if not exists tv_commands_pending_idx on public.tv_commands(family_id) where done_at is null;

create table if not exists public.tv_status (
  tv_id            uuid primary key references auth.users(id) on delete cascade,
  family_id        uuid not null references public.families(id) on delete cascade,
  name             text not null default 'TV',
  state            text not null default 'IDLE',
  message          text not null default '',
  video_id         uuid references public.videos(id) on delete set null,
  position_ms      bigint,
  completed_loops  bigint,
  engine           text,
  updated_at       timestamptz not null default now()
);

create table if not exists public.tv_pairing (
  code        text primary key,
  tv_id       uuid not null unique references auth.users(id) on delete cascade,
  expires_at  timestamptz not null
);

-- ---------------------------------------------------------------- gatilhos

create or replace function public._touch_video()
returns trigger
language plpgsql
set search_path = public
as $$
begin
  new.updated_at := now();
  new.updated_by := auth.uid();
  new.family_id := old.family_id;      -- um vídeo nunca muda de família
  return new;
end
$$;

drop trigger if exists videos_touch on public.videos;
create trigger videos_touch before update on public.videos
  for each row execute function public._touch_video();

-- Mantém a tabela de comandos pequena: apaga os de mais de 1 dia.
create or replace function public._prune_commands()
returns trigger
language plpgsql security definer
set search_path = public
as $$
begin
  delete from public.tv_commands
   where family_id = new.family_id and created_at < now() - interval '1 day';
  return new;
end
$$;

drop trigger if exists tv_commands_prune on public.tv_commands;
create trigger tv_commands_prune after insert on public.tv_commands
  for each row execute function public._prune_commands();

-- ---------------------------------------------------------------- RLS

alter table public.families    enable row level security;
alter table public.members     enable row level security;
alter table public.videos      enable row level security;
alter table public.tv_commands enable row level security;
alter table public.tv_status   enable row level security;
alter table public.tv_pairing  enable row level security;   -- sem políticas: só via funções

drop policy if exists "familia: ler" on public.families;
create policy "familia: ler" on public.families
  for select to authenticated using (id = public.my_family_id());

drop policy if exists "familia: renomear (admin)" on public.families;
create policy "familia: renomear (admin)" on public.families
  for update to authenticated
  using (id = public.my_family_id() and public.i_am_admin())
  with check (id = public.my_family_id());

drop policy if exists "membros: ler" on public.members;
create policy "membros: ler" on public.members
  for select to authenticated using (family_id = public.my_family_id());

drop policy if exists "membros: atualizar o proprio" on public.members;
create policy "membros: atualizar o proprio" on public.members
  for update to authenticated
  using (user_id = auth.uid())
  with check (user_id = auth.uid());

drop policy if exists "membros: remover" on public.members;
create policy "membros: remover" on public.members
  for delete to authenticated
  using (family_id = public.my_family_id() and (user_id = auth.uid() or public.i_am_admin()));

drop policy if exists "videos: ler" on public.videos;
create policy "videos: ler" on public.videos
  for select to authenticated using (family_id = public.my_family_id());

drop policy if exists "videos: incluir" on public.videos;
create policy "videos: incluir" on public.videos
  for insert to authenticated with check (family_id = public.my_family_id());

drop policy if exists "videos: alterar" on public.videos;
create policy "videos: alterar" on public.videos
  for update to authenticated
  using (family_id = public.my_family_id())
  with check (family_id = public.my_family_id());

drop policy if exists "videos: excluir" on public.videos;
create policy "videos: excluir" on public.videos
  for delete to authenticated using (family_id = public.my_family_id());

drop policy if exists "comandos: ler" on public.tv_commands;
create policy "comandos: ler" on public.tv_commands
  for select to authenticated using (family_id = public.my_family_id());

drop policy if exists "comandos: enviar" on public.tv_commands;
create policy "comandos: enviar" on public.tv_commands
  for insert to authenticated with check (family_id = public.my_family_id());

drop policy if exists "status: ler" on public.tv_status;
create policy "status: ler" on public.tv_status
  for select to authenticated using (family_id = public.my_family_id());

-- Permissões de coluna: ninguém se promove a administrador nem troca de família.
revoke all on public.families, public.members, public.videos, public.tv_commands,
              public.tv_status, public.tv_pairing from anon, authenticated;
grant select, update (name) on public.families to authenticated;
grant select, delete on public.members to authenticated;
grant update (display_name, last_seen) on public.members to authenticated;
grant select, insert, update, delete on public.videos to authenticated;
grant select on public.tv_commands to authenticated;
grant insert (tv_id, command, video_id) on public.tv_commands to authenticated;
grant select on public.tv_status to authenticated;

-- ---------------------------------------------------------------- funções

create or replace function public._random_code(len int)
returns text
language plpgsql volatile
set search_path = public
as $$
declare
  alphabet constant text := 'ABCDEFGHJKLMNPQRSTUVWXYZ23456789';   -- sem 0/O/1/I
  bytes bytea := extensions.gen_random_bytes(len);
  result text := '';
  i int;
begin
  for i in 0 .. len - 1 loop
    result := result || substr(alphabet, 1 + (get_byte(bytes, i) % 32), 1);
  end loop;
  return result;
end
$$;

-- Primeiro acesso: cria a (única) família e torna quem chamou administrador.
create or replace function public.create_family(p_family_name text, p_display_name text)
returns text
language plpgsql security definer
set search_path = public
as $$
declare
  v_code text;
  v_family uuid;
begin
  if auth.uid() is null then
    raise exception 'Sessão inválida.';
  end if;
  if exists (select 1 from public.families) then
    raise exception 'A família já foi criada. Peça o código de convite a quem administra.';
  end if;
  v_code := public._random_code(10);
  insert into public.families(name, join_code)
       values (coalesce(nullif(trim(p_family_name), ''), 'Família'), v_code)
    returning id into v_family;
  insert into public.members(user_id, family_id, display_name, kind, is_admin)
       values (auth.uid(), v_family, coalesce(nullif(trim(p_display_name), ''), 'Administrador'), 'phone', true)
  on conflict (user_id) do update
       set family_id = excluded.family_id, is_admin = true, display_name = excluded.display_name;
  return v_code;
end
$$;

create or replace function public.join_family(p_code text, p_display_name text)
returns uuid
language plpgsql security definer
set search_path = public
as $$
declare
  v_family uuid;
begin
  if auth.uid() is null then
    raise exception 'Sessão inválida.';
  end if;
  select id into v_family from public.families
   where join_code = upper(regexp_replace(coalesce(p_code, ''), '[^A-Za-z0-9]', '', 'g'));
  if v_family is null then
    perform pg_sleep(1);   -- atrasa tentativas de adivinhar o código
    raise exception 'Código da família inválido.';
  end if;
  insert into public.members(user_id, family_id, display_name, kind)
       values (auth.uid(), v_family, coalesce(nullif(trim(p_display_name), ''), 'Celular'), 'phone')
  on conflict (user_id) do update
       set family_id = excluded.family_id, display_name = excluded.display_name;
  return v_family;
end
$$;

create or replace function public.family_info()
returns jsonb
language sql stable security definer
set search_path = public
as $$
  select jsonb_build_object(
           'id', f.id,
           'name', f.name,
           'join_code', f.join_code,
           'is_admin', m.is_admin,
           'my_name', m.display_name)
    from public.members m
    join public.families f on f.id = m.family_id
   where m.user_id = auth.uid()
$$;

create or replace function public.rotate_join_code()
returns text
language plpgsql security definer
set search_path = public
as $$
declare
  v_code text := public._random_code(10);
begin
  if not public.i_am_admin() then
    raise exception 'Somente o administrador pode trocar o código.';
  end if;
  update public.families set join_code = v_code where id = public.my_family_id();
  return v_code;
end
$$;

-- TV: pede um código de 6 dígitos (válido por 15 minutos) para ser pareada.
create or replace function public.tv_request_pairing()
returns text
language plpgsql security definer
set search_path = public
as $$
declare
  v_code text;
begin
  if auth.uid() is null then
    raise exception 'Sessão inválida.';
  end if;
  if not exists (select 1 from auth.users where id = auth.uid()) then
    raise exception 'SESSAO_INVALIDA';   -- usuário apagado: a TV cria uma sessão nova
  end if;
  delete from public.tv_pairing where tv_id = auth.uid() or expires_at < now();
  loop
    v_code := lpad((floor(random() * 1000000))::int::text, 6, '0');
    begin
      insert into public.tv_pairing(code, tv_id, expires_at)
           values (v_code, auth.uid(), now() + interval '15 minutes');
      exit;
    exception when unique_violation then
      -- código já em uso: tenta outro
    end;
  end loop;
  return v_code;
end
$$;

-- Celular da família: pareia a TV que mostra o código.
create or replace function public.pair_tv(p_code text, p_name text)
returns uuid
language plpgsql security definer
set search_path = public
as $$
declare
  v_family uuid := public.my_family_id();
  v_tv uuid;
  v_name text := coalesce(nullif(trim(p_name), ''), 'TV');
begin
  if v_family is null then
    raise exception 'Entre na família antes de conectar a TV.';
  end if;
  select tv_id into v_tv from public.tv_pairing
   where code = regexp_replace(coalesce(p_code, ''), '[^0-9]', '', 'g') and expires_at > now();
  if v_tv is null then
    raise exception 'Código da TV inválido ou expirado. Confira o número na tela da TV.';
  end if;
  insert into public.members(user_id, family_id, display_name, kind)
       values (v_tv, v_family, v_name, 'tv')
  on conflict (user_id) do update
       set family_id = excluded.family_id, display_name = excluded.display_name, kind = 'tv';
  insert into public.tv_status(tv_id, family_id, name)
       values (v_tv, v_family, v_name)
  on conflict (tv_id) do update set family_id = excluded.family_id, name = excluded.name;
  delete from public.tv_pairing where tv_id = v_tv;
  return v_tv;
end
$$;

-- TV: uma chamada a cada poucos segundos. Informa se está pareada e entrega
-- (marcando como feitos) os comandos pendentes dos últimos 2 minutos.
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

  update public.members set last_seen = now() where user_id = auth.uid();

  with picked as (
    update public.tv_commands c
       set done_at = now()
     where c.family_id = v_family
       and c.done_at is null
       and (c.tv_id is null or c.tv_id = auth.uid())
       and c.created_at > now() - interval '2 minutes'
    returning c.id, c.command, c.video_id, c.created_at
  )
  select coalesce(jsonb_agg(jsonb_build_object('id', id, 'command', command, 'video_id', video_id)
                            order by created_at), '[]'::jsonb)
    into v_commands
    from picked;

  return jsonb_build_object('paired', true, 'family_name', v_name, 'tv_name', v_tv_name,
                            'commands', v_commands);
end
$$;

-- TV: informa o que está tocando (o celular mostra isso).
create or replace function public.tv_report_status(
  p_state text, p_message text, p_video_id uuid, p_position_ms bigint,
  p_completed_loops bigint, p_engine text)
returns void
language plpgsql security definer
set search_path = public
as $$
declare
  v_family uuid;
begin
  select family_id into v_family from public.members where user_id = auth.uid() and kind = 'tv';
  if v_family is null then
    raise exception 'Esta TV não está pareada.';
  end if;
  insert into public.tv_status(tv_id, family_id, state, message, video_id, position_ms,
                               completed_loops, engine, updated_at)
       values (auth.uid(), v_family, coalesce(p_state, 'IDLE'), left(coalesce(p_message, ''), 300),
               (select id from public.videos where id = p_video_id and family_id = v_family),
               p_position_ms, p_completed_loops, p_engine, now())
  on conflict (tv_id) do update
       set state = excluded.state, message = excluded.message, video_id = excluded.video_id,
           position_ms = excluded.position_ms, completed_loops = excluded.completed_loops,
           engine = excluded.engine, updated_at = now();
end
$$;

-- Quem pode chamar o quê.
revoke execute on function public._random_code(int) from public, anon, authenticated;
revoke execute on function public._touch_video() from public, anon, authenticated;
revoke execute on function public._prune_commands() from public, anon, authenticated;
revoke execute on function public.my_family_id() from public, anon;
revoke execute on function public.i_am_admin() from public, anon;
revoke execute on function public.create_family(text, text) from public, anon;
revoke execute on function public.join_family(text, text) from public, anon;
revoke execute on function public.family_info() from public, anon;
revoke execute on function public.rotate_join_code() from public, anon;
revoke execute on function public.tv_request_pairing() from public, anon;
revoke execute on function public.pair_tv(text, text) from public, anon;
revoke execute on function public.tv_poll() from public, anon;
revoke execute on function public.tv_report_status(text, text, uuid, bigint, bigint, text) from public, anon;

grant execute on function public.my_family_id() to authenticated;
grant execute on function public.i_am_admin() to authenticated;
grant execute on function public.create_family(text, text) to authenticated;
grant execute on function public.join_family(text, text) to authenticated;
grant execute on function public.family_info() to authenticated;
grant execute on function public.rotate_join_code() to authenticated;
grant execute on function public.tv_request_pairing() to authenticated;
grant execute on function public.pair_tv(text, text) to authenticated;
grant execute on function public.tv_poll() to authenticated;
grant execute on function public.tv_report_status(text, text, uuid, bigint, bigint, text) to authenticated;

-- ---------------------------------------------------------------- tempo real

do $$
begin
  if exists (select 1 from pg_publication where pubname = 'supabase_realtime') then
    begin
      alter publication supabase_realtime add table public.videos;
    exception when duplicate_object then null;
    end;
    begin
      alter publication supabase_realtime add table public.tv_status;
    exception when duplicate_object then null;
    end;
    begin
      alter publication supabase_realtime add table public.members;
    exception when duplicate_object then null;
    end;
  end if;
end
$$;
