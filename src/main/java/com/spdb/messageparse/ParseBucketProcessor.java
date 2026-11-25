package com.spdb.messageparse;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import javax.sql.DataSource;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

@Component
public class ParseBucketProcessor {
    private static final int BATCH_SIZE = 500;

    private final DataSource sourceDataSource;
    private final JdbcTemplate sourceJdbc;
    private final NamedParameterJdbcTemplate targetJdbc;
    private final TransactionTemplate targetTransaction;
    private final RequestMessageParser messageParser;

    public ParseBucketProcessor(@Qualifier("bxdsDataSource") DataSource sourceDataSource,
                                @Qualifier("bxdsJdbcTemplate") NamedParameterJdbcTemplate sourceNamedJdbc,
                                NamedParameterJdbcTemplate targetJdbc,
                                org.springframework.transaction.PlatformTransactionManager transactionManager,
                                RequestMessageParser messageParser) {
        this.sourceDataSource = sourceDataSource;
        this.sourceJdbc = sourceNamedJdbc.getJdbcTemplate();
        this.targetJdbc = targetJdbc;
        this.targetTransaction = new TransactionTemplate(transactionManager);
        this.messageParser = messageParser;
    }

    public ParseBucketResult process(long taskId, LocalDate date, int bucketNo, Map<String, String> catalog) {
        return process(taskId, date, bucketNo, catalog, "msg_flow_log_request partition(p"
                + date.toString().replace("-", "") + ")");
    }

    public ParseBucketResult process(long taskId, LocalDate date, int bucketNo, Map<String, String> catalog,
                                     String sourceTable) {
        List<RequestRow> batch = new ArrayList<>(BATCH_SIZE);
        Counters counters = new Counters();
        String sql = """
                select source_ip, trans_id, txn_code, txn_time, message_type, request_message
                  from %s
                 where mod(ora_hash(trans_id), ?) = ?
                """.formatted(ParseSourceTable.expression(sourceTable, date));
        try {
            sourceJdbc.query(connection -> {
                PreparedStatement statement = connection.prepareStatement(sql,
                        ResultSet.TYPE_FORWARD_ONLY, ResultSet.CONCUR_READ_ONLY);
                statement.setFetchSize(BATCH_SIZE);
                statement.setInt(1, ParseTaskService.BUCKET_COUNT);
                statement.setInt(2, bucketNo);
                return statement;
            }, resultSet -> {
                batch.add(new RequestRow(resultSet.getString("source_ip"), resultSet.getString("trans_id"),
                        resultSet.getString("txn_code"), resultSet.getLong("txn_time"), resultSet.getString("message_type"),
                        resultSet.getBytes("request_message")));
                if (batch.size() >= BATCH_SIZE) {
                    flush(taskId, bucketNo, batch, catalog, counters);
                    batch.clear();
                }
            });
            if (!batch.isEmpty()) {
                flush(taskId, bucketNo, batch, catalog, counters);
            }
            return counters.result();
        } catch (RuntimeException e) {
            throw e;
        }
    }

    private void flush(long taskId, int bucketNo, List<RequestRow> requests,
                       Map<String, String> catalog, Counters counters) {
        List<ParsedRow> parsedRows = new ArrayList<>(requests.size());
        List<ErrorRow> errors = new ArrayList<>();
        for (RequestRow request : requests) {
            try {
                String serviceCode = serviceCode(request.txnCode());
                String tranCode = catalog.get(serviceCode);
                if (tranCode == null) {
                    continue;
                }
                ParsedMessage parsed = messageParser.parse(request.messageType(), request.message());
                parsedRows.add(new ParsedRow(request, serviceCode, tranCode, parsed));
            } catch (Exception e) {
                errors.add(error(taskId, bucketNo, request, "PARSE", shorten(e.getMessage())));
            }
        }
        if (parsedRows.isEmpty() && errors.isEmpty()) {
            counters.processed += requests.size();
            return;
        }
        targetTransaction.executeWithoutResult(status -> {
            targetJdbc.getJdbcTemplate().batchUpdate("""
                    insert into msg_flow_request_parse(source_ip, trans_id, s_code, txn_time, consumer_sys_id, tran_seq_no, tran_code, tran_date, updated_at)
                    values (?, ?, ?, ?, ?, ?, ?, ?, current_timestamp)
                    """, parsedRows, requests.size(), (ps, row) -> {
                ps.setString(1, row.request().sourceIp());
                ps.setString(2, row.request().transId());
                ps.setString(3, row.serviceCode());
                ps.setLong(4, row.request().txnTime());
                ps.setString(5, row.parsed().consumerSysId());
                ps.setString(6, row.parsed().tranSeqNo());
                ps.setString(7, firstFour(row.tranCode()));
                ps.setString(8, row.parsed().tranDate());
            });
            if (!errors.isEmpty()) {
                targetJdbc.getJdbcTemplate().batchUpdate("""
                        insert into msg_flow_request_parse_error(task_id, bucket_no, source_ip, trans_id, txn_code, txn_time, message_type, error_type, error_message)
                        values (?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """, errors, errors.size(), (ps, error) -> {
                    ps.setLong(1, error.taskId());
                    ps.setInt(2, error.bucketNo());
                    ps.setString(3, error.request().sourceIp());
                    ps.setString(4, error.request().transId());
                    ps.setString(5, error.request().txnCode());
                    ps.setLong(6, error.request().txnTime());
                    ps.setString(7, error.request().messageType());
                    ps.setString(8, error.errorType());
                    ps.setString(9, error.message());
                });
            }
        });
        counters.processed += requests.size();
        counters.success += parsedRows.size();
        counters.errors += errors.size();
    }

    private ErrorRow error(long taskId, int bucketNo, RequestRow row, String type, String message) {
        return new ErrorRow(taskId, bucketNo, row, type, message);
    }

    private String serviceCode(String txnCode) {
        if (txnCode == null || txnCode.isBlank()) {
            throw new RequestMessageParser.MessageParseException("txn_code为空");
        }
        int separator = txnCode.indexOf('&');
        return (separator < 0 ? txnCode : txnCode.substring(0, separator)).trim();
    }

    private String firstFour(String value) {
        return value == null ? null : value.substring(0, Math.min(4, value.length()));
    }

    private String shorten(String message) {
        if (message == null || message.isBlank()) {
            return "未知解析错误";
        }
        return message.length() <= 2000 ? message : message.substring(0, 2000);
    }

    private record RequestRow(String sourceIp, String transId, String txnCode, long txnTime,
                              String messageType, byte[] message) {
    }

    private record ParsedRow(RequestRow request, String serviceCode, String tranCode, ParsedMessage parsed) {
    }

    private record ErrorRow(long taskId, int bucketNo, RequestRow request, String errorType, String message) {
    }

    private static final class Counters {
        private long processed;
        private long success;
        private long errors;

        private ParseBucketResult result() {
            return new ParseBucketResult(processed, success, errors);
        }
    }
}
