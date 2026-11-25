alter table msg_flow_request_parse_task add column if not exists source_table varchar(257);
comment on column msg_flow_request_parse_task.source_table is '请求报文解析源表；为空时读取默认请求表日期分区';
