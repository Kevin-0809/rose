package com.spdb.collect;

import com.spdb.message.utils.SopSerialUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;

import java.io.IOException;
import java.io.InputStream;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Service
public class CbsMessageCollectService {
    private static final Logger log = LoggerFactory.getLogger(CbsMessageCollectService.class);
    private static final String SUCCESS_RESPONSE_CODE = "AAAAAAA";
    private static final String MESSAGE_TYPE = "sop";
    private static final int INSERT_BATCH_SIZE = 200;
    private static final int FETCH_SIZE = 500;
    private static final int MAX_ERRORS = 50;

    private static final String INSERT_SQL = """
            insert into msg_flow_log_request (
                source_ip, trans_id, txn_code, txn_time, message_type,
                request_message, global_seq_no, tran_teller_no
            ) values (
                :sourceIp, :transId, :txnCode, :txnTime, :messageType,
                :requestMessage, :globalSeqNo, :tranTellerNo
            )
            """;

    private final NamedParameterJdbcTemplate cbsdsJdbc;
    private final NamedParameterJdbcTemplate jdbc;
    private final TransactionTemplate transactionTemplate;
    private final SnowflakeIdGenerator idGenerator;
    private final String sourceTable;

    public CbsMessageCollectService(@Qualifier("cbsdsJdbcTemplate") NamedParameterJdbcTemplate cbsdsJdbc,
                                    NamedParameterJdbcTemplate jdbc,
                                    PlatformTransactionManager transactionManager,
                                    SnowflakeIdGenerator idGenerator,
                                    @Value("${rose.collect.528.table:cbs.bjybw}") String sourceTable) {
        this.cbsdsJdbc = cbsdsJdbc;
        this.jdbc = jdbc;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
        this.idGenerator = idGenerator;
        this.sourceTable = sourceTable;
    }

    public CbsCollectResult collect(CbsCollectForm form) {
        String validationError = form.validationError();
        if (validationError != null) {
            throw new IllegalArgumentException(validationError);
        }
        List<String> tranCodes = form.tranCodeList();
        Long jioyno = form.jioynoValue();
        Map<String, String> esfServiceCodes = loadEsfServiceCodes(tranCodes);
        List<String> requestedFallbackTranCodes = tranCodes.stream()
                .filter(tranCode -> !esfServiceCodes.containsKey(tranCode))
                .toList();

        Run run = new Run(form.cleanSourceIp(), esfServiceCodes, requestedFallbackTranCodes);
        streamRows(jioyno, tranCodes, form.successOnly(), run::accept);
        run.flush();

        log.info("528 message collection completed, sourceIp={}, jioyno={}, category={}, tranCodes={}, "
                        + "scannedRows={}, insertedRows={}, skippedRows={}, fallbackTranCodes={}",
                run.sourceIp, jioyno, form.cleanResponseCategory(), tranCodes,
                run.scannedRows, run.insertedRows, run.skippedRows, run.fallbackTranCodes);
        return new CbsCollectResult(run.scannedRows, run.insertedRows, run.skippedRows,
                List.copyOf(run.fallbackTranCodes), List.copyOf(run.errors));
    }

    private Map<String, String> loadEsfServiceCodes(List<String> tranCodes) {
        if (tranCodes.isEmpty()) {
            return Map.of();
        }
        Map<String, String> esfServiceCodes = new LinkedHashMap<>();
        jdbc.query("""
                select upper(trim(tran_code)) as tran_code,
                       trim(esf_service_code) as esf_service_code
                from tp_online_service_in
                where upper(trim(tran_code)) in (:tranCodes)
                order by tran_code, esf_service_code
                """, new MapSqlParameterSource("tranCodes", tranCodes), rs -> {
            String tranCode = rs.getString("tran_code");
            String esfServiceCode = rs.getString("esf_service_code");
            if (StringUtils.hasText(tranCode) && StringUtils.hasText(esfServiceCode)) {
                esfServiceCodes.putIfAbsent(tranCode, esfServiceCode.replace(".", ""));
            }
        });
        return esfServiceCodes;
    }

    private void streamRows(Long jioyno, List<String> tranCodes, boolean successOnly,
                            SourceRowConsumer consumer) {
        List<String> conditions = new ArrayList<>();
        if (jioyno != null) {
            conditions.add("jioyno = ?");
        }
        if (!tranCodes.isEmpty()) {
            String placeholders = String.join(", ", Collections.nCopies(tranCodes.size(), "?"));
            conditions.add("upper(trim(jiaoym)) in (" + placeholders + ")");
        }
        if (successOnly) {
            conditions.add("trim(yycwdm) = '" + SUCCESS_RESPONSE_CODE + "'");
        }
        StringBuilder sql = new StringBuilder(
                "select jioyno, upper(trim(jiaoym)) as tran_code, jio1gy, yuansj from ")
                .append(sourceTable);
        if (!conditions.isEmpty()) {
            sql.append(" where ").append(String.join(" and ", conditions));
        }
        sql.append(" order by jioyno");

        cbsdsJdbc.getJdbcTemplate().execute((Connection connection) -> {
            boolean autoCommit = connection.getAutoCommit();
            connection.setAutoCommit(false);
            try (PreparedStatement statement = connection.prepareStatement(sql.toString(),
                    ResultSet.TYPE_FORWARD_ONLY, ResultSet.CONCUR_READ_ONLY)) {
                statement.setFetchSize(FETCH_SIZE);
                int parameterIndex = 1;
                if (jioyno != null) {
                    statement.setLong(parameterIndex++, jioyno);
                }
                for (String tranCode : tranCodes) {
                    statement.setString(parameterIndex++, tranCode);
                }
                try (ResultSet rs = statement.executeQuery()) {
                    while (rs.next()) {
                        consumer.accept(rs.getLong("jioyno"), rs.getString("tran_code"),
                                rs.getString("jio1gy"), readMessage(rs));
                    }
                }
            } finally {
                connection.setAutoCommit(autoCommit);
            }
            return null;
        });
    }

    private byte[] readMessage(ResultSet rs) throws SQLException {
        byte[] message = rs.getBytes("yuansj");
        if (message != null) {
            return message;
        }
        try (InputStream in = rs.getBinaryStream("yuansj")) {
            return in == null ? null : in.readAllBytes();
        } catch (IOException ex) {
            throw new SQLException("读取 yuansj 报文字节失败", ex);
        }
    }

    private SqlParameterSource targetParams(TargetRow row) {
        return new MapSqlParameterSource()
                .addValue("sourceIp", row.sourceIp())
                .addValue("transId", row.transId())
                .addValue("txnCode", row.txnCode())
                .addValue("txnTime", row.txnTime())
                .addValue("messageType", MESSAGE_TYPE)
                .addValue("requestMessage", row.message(), Types.BINARY)
                .addValue("globalSeqNo", row.globalSeqNo())
                .addValue("tranTellerNo", row.tranTellerNo());
    }

    private static String trimToNull(String value) {
        return StringUtils.hasText(value) ? value.trim() : null;
    }

    @FunctionalInterface
    private interface SourceRowConsumer {
        void accept(long jioyno, String tranCode, String teller, byte[] message) throws SQLException;
    }

    private record TargetRow(String sourceIp, String transId, String txnCode, long txnTime,
                             String globalSeqNo, String tranTellerNo, byte[] message) {
    }

    private final class Run {
        private final String sourceIp;
        private final Map<String, String> esfServiceCodes;
        private final Set<String> fallbackTranCodes = new LinkedHashSet<>();
        private final List<TargetRow> pending = new ArrayList<>(INSERT_BATCH_SIZE);
        private final List<String> errors = new ArrayList<>();
        private int scannedRows;
        private int insertedRows;
        private int skippedRows;

        private Run(String sourceIp, Map<String, String> esfServiceCodes,
                    List<String> requestedFallbackTranCodes) {
            this.sourceIp = sourceIp;
            this.esfServiceCodes = esfServiceCodes;
            this.fallbackTranCodes.addAll(requestedFallbackTranCodes);
        }

        private void accept(long jioyno, String tranCode, String teller, byte[] message) {
            scannedRows++;
            String normalizedTranCode = trimToNull(tranCode);
            try {
                String globalSeqNo = SopSerialUtils.extractGlobalSerialNo(message);
                if (normalizedTranCode != null && !esfServiceCodes.containsKey(normalizedTranCode)) {
                    fallbackTranCodes.add(normalizedTranCode);
                }
                pending.add(new TargetRow(sourceIp, Long.toString(idGenerator.nextId()),
                        txnCode(normalizedTranCode), System.currentTimeMillis(),
                        globalSeqNo, trimToNull(teller), message));
            } catch (RuntimeException ex) {
                skippedRows++;
                if (errors.size() < MAX_ERRORS) {
                    errors.add("jioyno=" + jioyno + " 跳过：" + ex.getMessage());
                }
                return;
            }
            if (pending.size() >= INSERT_BATCH_SIZE) {
                flush();
            }
        }

        private void flush() {
            if (pending.isEmpty()) {
                return;
            }
            List<TargetRow> rows = List.copyOf(pending);
            pending.clear();
            transactionTemplate.executeWithoutResult(status -> jdbc.batchUpdate(INSERT_SQL,
                    rows.stream().map(CbsMessageCollectService.this::targetParams)
                            .toArray(SqlParameterSource[]::new)));
            insertedRows += rows.size();
        }

        private String txnCode(String tranCode) {
            String code = tranCode == null ? "" : tranCode;
            return esfServiceCodes.getOrDefault(code, code) + "&" + MESSAGE_TYPE;
        }
    }
}
