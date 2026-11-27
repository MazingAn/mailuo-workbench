-- 财务域的可选建模脚本。由财务模块启用时安装。
create table if not exists finance_invoices (
  id uuid primary key,
  version bigint not null default 1 check (version > 0),
  organization_id text not null check (btrim(organization_id) <> ''),
  created_by text not null check (btrim(created_by) <> ''),
  source_file_id text not null check (btrim(source_file_id) <> ''),
  source_file_version bigint not null check (source_file_version > 0),
  source_locator text,
  invoice_type text,
  invoice_code text,
  invoice_number text,
  issued_on date,
  seller_name text,
  seller_tax_id text,
  buyer_name text,
  buyer_tax_id text,
  currency char(3),
  net_amount numeric(20,4),
  tax_amount numeric(20,4),
  gross_amount numeric(20,4),
  created_at timestamptz not null default current_timestamp,
  updated_at timestamptz not null default current_timestamp
);
create index if not exists finance_invoices_source on finance_invoices(source_file_id, source_file_version);
create index if not exists finance_invoices_lookup on finance_invoices(organization_id, seller_tax_id, invoice_code, invoice_number);
