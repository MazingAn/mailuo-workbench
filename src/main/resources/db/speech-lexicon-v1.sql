create table if not exists speech_vocabulary_entries (id text primary key, version bigint not null, content text not null);
create table if not exists speech_vocabulary_snapshots (cursor text primary key, owner text not null, authorization_version text not null, expires_at timestamptz not null, content text not null);
create index if not exists speech_vocabulary_snapshots_owner on speech_vocabulary_snapshots(owner, expires_at);
