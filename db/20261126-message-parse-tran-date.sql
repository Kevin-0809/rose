alter table msg_flow_request_parse add column if not exists tran_date varchar(32);
comment on column msg_flow_request_parse.tran_date is '请求报文TranDate原值，缺失时为空';
