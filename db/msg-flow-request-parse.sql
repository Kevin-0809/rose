create table if not exists msg_flow_request_parse (
    source_ip varchar(64) not null,
    trans_id varchar(64) not null,
    s_code varchar(64),
    txn_time bigint not null,
    consumer_sys_id varchar(64),
    tran_seq_no varchar(64),
    tran_date varchar(32),
    tran_code varchar(16),
    return_code varchar(32),
    updated_at timestamp not null default current_timestamp,
    constraint pk_msg_flow_request_parse primary key (source_ip, trans_id)
);
alter table msg_flow_request_parse add column if not exists tran_date varchar(32);

create table if not exists msg_flow_request_parse_task (
    task_id bigserial primary key,
    process_date date not null,
    source_table varchar(257),
    parallelism integer not null,
    status varchar(32) not null default 'CREATED',
    total_bucket_count integer not null default 6000,
    completed_bucket_count integer not null default 0,
    processed_count bigint not null default 0,
    success_count bigint not null default 0,
    error_count bigint not null default 0,
    error_message varchar(2000),
    created_at timestamp not null default current_timestamp,
    started_at timestamp,
    finished_at timestamp,
    updated_at timestamp not null default current_timestamp,
    constraint ck_msg_flow_parse_task_status check (status in ('CREATED','RUNNING','COMPLETED','FAILED')),
    constraint ck_msg_flow_parse_task_parallelism check (parallelism between 1 and 64)
);

alter table msg_flow_request_parse_task add column if not exists source_table varchar(257);
update msg_flow_request_parse_task
   set source_table = 'msg_flow_log_request partition(p' || to_char(process_date, 'YYYYMMDD') || ')'
 where source_table is null or trim(source_table) = '';

create unique index if not exists uk_msg_flow_parse_task_active_date
    on msg_flow_request_parse_task(process_date)
    where status in ('CREATED', 'RUNNING');

create table if not exists msg_flow_request_parse_bucket (
    task_id bigint not null,
    bucket_no integer not null,
    status varchar(32) not null default 'PENDING',
    attempts integer not null default 0,
    processed_count bigint not null default 0,
    success_count bigint not null default 0,
    error_count bigint not null default 0,
    error_message varchar(2000),
    started_at timestamp,
    finished_at timestamp,
    updated_at timestamp not null default current_timestamp,
    constraint pk_msg_flow_parse_bucket primary key (task_id, bucket_no),
    constraint fk_msg_flow_parse_bucket_task foreign key (task_id) references msg_flow_request_parse_task(task_id),
    constraint ck_msg_flow_parse_bucket_no check (bucket_no between 0 and 5999),
    constraint ck_msg_flow_parse_bucket_status check (status in ('PENDING','RUNNING','SUCCESS','FAILED'))
);

create index if not exists idx_msg_flow_parse_bucket_status
    on msg_flow_request_parse_bucket(task_id, status, bucket_no);

drop index if exists uk_msg_flow_parse_error_item;

create table if not exists msg_flow_request_parse_error (
    error_id bigserial primary key,
    task_id bigint not null,
    bucket_no integer not null,
    source_ip varchar(64) not null,
    trans_id varchar(64) not null,
    txn_code varchar(64),
    txn_time bigint,
    message_type varchar(32),
    error_type varchar(64) not null,
    error_message varchar(2000) not null,
    created_at timestamp not null default current_timestamp,
    constraint fk_msg_flow_parse_error_task foreign key (task_id) references msg_flow_request_parse_task(task_id)
);
