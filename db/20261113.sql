-- Add transaction-code migration flag for converting SOP requests to SOP2CBSP.
alter table ana_tran_code_service_mapping
    add column if not exists sop_to_sop2cbsp boolean not null default false;

comment on column ana_tran_code_service_mapping.sop_to_sop2cbsp
    is '交易码迁移时是否将sop报文转换为sop2cbsp';
