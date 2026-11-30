create table if not exists infra_schema_version (
    version integer primary key, applied_at timestamptz not null default now()
);
create table if not exists auth_roles (
    id varchar(128) primary key, name varchar(200) not null,
    permissions text[] not null, enabled boolean not null, version bigint not null
);
create table if not exists auth_grants (
    id uuid primary key, person_id varchar(256) not null, role_id varchar(128) not null references auth_roles(id),
    scope varchar(24) not null check (scope in ('ALL','SELF','DEPARTMENT','DESCENDANTS')),
    organization_ids text[] not null, created_by varchar(256) not null, created_at timestamptz not null default now(),
    effective_until timestamptz
);
create index if not exists auth_grants_person on auth_grants(person_id);
create table if not exists auth_grant_requests (
    created_by varchar(256) not null, request_id uuid not null, grant_id uuid not null,
    parameters text[] not null, created_at timestamptz not null default now(), revoked_at timestamptz,
    primary key (created_by, request_id)
);
create index if not exists auth_grant_requests_grant on auth_grant_requests(grant_id);
create table if not exists operation_audit (
    id uuid primary key, actor_id varchar(256), occurred_at timestamptz not null default now(),
    completed_at timestamptz, method varchar(8) not null, action varchar(250) not null,
    object_id varchar(256), result integer, before_data jsonb, after_data jsonb,
    request_data jsonb, client_address varchar(100), outcome varchar(24) not null default 'STARTED'
);
create index if not exists audit_actor_time on operation_audit(actor_id,occurred_at desc);
create index if not exists audit_object_time on operation_audit(object_id,occurred_at desc);
create index if not exists audit_time on operation_audit(occurred_at desc,id);
create index if not exists audit_login_failures on operation_audit(client_address,lower(request_data->>'username'),occurred_at) where action='/api/v1/auth/login' and result=401;
create table if not exists model_routes (
    id varchar(128) primary key, name varchar(200) not null, base_url text not null, model_name varchar(256) not null,
    api_key text not null, enabled boolean not null, version bigint not null,
    input_price numeric(18,6) not null check(input_price >= 0), output_price numeric(18,6) not null check(output_price >= 0),
    currency varchar(12) not null, max_output integer not null check(max_output between 1 and 32768)
);
create table if not exists model_allowances (
    person_id varchar(256) not null, route_id varchar(128) not null references model_routes(id),
    daily_limit bigint not null check(daily_limit between 1 and 1000000000),
    enabled boolean not null, primary key(person_id,route_id)
);
create table if not exists model_default_route (
    singleton boolean primary key check(singleton),
    route_id varchar(128) not null references model_routes(id)
);
create table if not exists model_calls (
    id uuid primary key, person_id varchar(256) not null, route_id varchar(128) not null,
    occurred_at timestamptz not null default now(), completed_at timestamptz,
    state varchar(24) not null, reserved_tokens bigint not null,
    input_tokens bigint, output_tokens bigint, reported boolean not null default false,
    cost numeric(38,12), currency varchar(12) not null, error_code varchar(48)
);
do $meter_precision$
begin
    if exists(select 1 from pg_attribute where attrelid='model_calls'::regclass and attname='cost'
        and format_type(atttypid,atttypmod) <> 'numeric(38,12)') then
        alter table model_calls alter column cost type numeric(38,12);
    end if;
end
$meter_precision$;
create index if not exists model_calls_person_time on model_calls(person_id,occurred_at);
alter table model_calls add column if not exists meeting_operation varchar(16)
    check (meeting_operation in ('AGENDA','INSIGHTS','MINUTES'));
create index if not exists model_calls_meeting_time on model_calls(occurred_at) where meeting_operation is not null;
alter table model_calls add column if not exists work_type varchar(40);
create index if not exists model_calls_company_time on model_calls(occurred_at);
create table if not exists model_desktop_calls (
    call_id uuid primary key references model_calls(id), person_id varchar(256) not null, request_id uuid not null,
    object_scope text not null, route_version bigint not null, input_bytes bigint not null, message_count integer not null,
    input_price numeric(18,6), output_price numeric(18,6), response_id varchar(256),
    unique(person_id,request_id)
);
create table if not exists meeting_model_budget (
    singleton boolean primary key check(singleton), daily_limit bigint not null check(daily_limit between 0 and 1000000000),
    warning_percent integer not null check(warning_percent between 1 and 99), version bigint not null
);
insert into meeting_model_budget(singleton,daily_limit,warning_percent,version)
    values(true,1000000,80,1) on conflict do nothing;
create table if not exists meeting_asr_usage (
    scope uuid not null, chunk_id uuid not null, audio_ms bigint not null check(audio_ms >= 0),
    occurred_at timestamptz not null default now(), primary key(scope,chunk_id)
);
create index if not exists meeting_asr_usage_time on meeting_asr_usage(occurred_at);
insert into infra_schema_version(version) values(1) on conflict do nothing;
