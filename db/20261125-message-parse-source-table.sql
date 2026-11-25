alter table msg_flow_request_parse_task add column if not exists source_table varchar(257);
update msg_flow_request_parse_task
   set source_table = 'msg_flow_log_request partition(p' || to_char(process_date, 'YYYYMMDD') || ')'
 where source_table is null or trim(source_table) = '';
comment on column msg_flow_request_parse_task.source_table is '请求报文解析源表或显式分区表达式';
