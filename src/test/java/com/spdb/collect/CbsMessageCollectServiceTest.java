package com.spdb.collect;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.sql.Types;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class CbsMessageCollectServiceTest {

    private NamedParameterJdbcTemplate sourceJdbc;
    private NamedParameterJdbcTemplate targetJdbc;
    private CbsMessageCollectService service;

    @BeforeEach
    void setUp() {
        DriverManagerDataSource sourceDataSource = new DriverManagerDataSource(
                "jdbc:h2:mem:cbs_collect_source_" + System.nanoTime()
                        + ";MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
        DriverManagerDataSource targetDataSource = new DriverManagerDataSource(
                "jdbc:h2:mem:cbs_collect_target_" + System.nanoTime()
                        + ";MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
        sourceJdbc = new NamedParameterJdbcTemplate(sourceDataSource);
        targetJdbc = new NamedParameterJdbcTemplate(targetDataSource);
        sourceJdbc.getJdbcTemplate().execute("""
                create table bjybw (
                    jioyno bigint primary key,
                    jiaoym char(4),
                    yycwdm char(7),
                    jio1gy char(8),
                    yuansj binary varying(4000)
                )
                """);
        targetJdbc.getJdbcTemplate().execute("""
                create table tp_online_service_in (
                    tran_code varchar(32),
                    esf_service_code varchar(200)
                )
                """);
        targetJdbc.getJdbcTemplate().execute("""
                create table msg_flow_log_request (
                    source_ip varchar(64),
                    trans_id varchar(64),
                    txn_code varchar(128),
                    txn_time bigint,
                    message_type varchar(32),
                    request_message binary varying(4000),
                    global_seq_no varchar(64),
                    tran_teller_no varchar(64)
                )
                """);
        service = new CbsMessageCollectService(sourceJdbc, targetJdbc,
                new DataSourceTransactionManager(targetDataSource),
                new SnowflakeIdGenerator(0, 0), "bjybw");
    }

    @Test
    void collectsOnlySuccessRowsAndSkipsUnparsableMessages() {
        mapping("2101", "S03003001.4FcyCollCrspBnkLkgQry");
        byte[] successPacket = packet(1, 2, 3, 9132);
        insertSource(1L, "2101", "AAAAAAA", "T001", successPacket);
        insertSource(2L, "2102", "E000001", "T002", packet(4, 5, 6, 9132));
        insertSource(3L, "2101", "AAAAAAA", "T003", new byte[10]);

        CbsCollectResult result = service.collect(new CbsCollectForm("10.0.0.1", null, "2101,2102", "SUCCESS"));

        assertThat(result.scannedRows()).isEqualTo(2);
        assertThat(result.insertedRows()).isEqualTo(1);
        assertThat(result.skippedRows()).isEqualTo(1);
        assertThat(result.fallbackTranCodes()).containsExactly("2102");
        assertThat(result.errors()).hasSize(1).first().asString().contains("jioyno=3");

        List<Map<String, Object>> rows = targetJdbc.getJdbcTemplate()
                .queryForList("select * from msg_flow_log_request");
        assertThat(rows).hasSize(1);
        Map<String, Object> row = rows.get(0);
        assertThat(row.get("source_ip")).isEqualTo("10.0.0.1");
        assertThat(String.valueOf(row.get("trans_id"))).matches("\\d{18,19}");
        assertThat(row.get("txn_code")).isEqualTo("S030030014FcyCollCrspBnkLkgQry&sop");
        assertThat(row.get("message_type")).isEqualTo("sop");
        assertThat(row.get("global_seq_no")).isEqualTo("00002501010003");
        assertThat(row.get("tran_teller_no")).isEqualTo("T001");
        assertThat((byte[]) row.get("request_message")).isEqualTo(successPacket);
        assertThat(((Number) row.get("txn_time")).longValue()).isPositive();
    }

    @Test
    void collectsAllRowsAndFallsBackToFourDigitCode() {
        mapping("2101", "S03003001.4FcyCollCrspBnkLkgQry");
        insertSource(1L, "2101", "AAAAAAA", "T001", packet(1, 2, 3, 9132));
        insertSource(2L, "2102", "E000001", "T002", packet(4, 5, 6, 9132));

        CbsCollectResult result = service.collect(new CbsCollectForm("10.0.0.1", null, "2101,2102", "ALL"));

        assertThat(result.scannedRows()).isEqualTo(2);
        assertThat(result.insertedRows()).isEqualTo(2);
        assertThat(result.skippedRows()).isZero();
        assertThat(result.fallbackTranCodes()).containsExactly("2102");

        List<Map<String, Object>> rows = targetJdbc.getJdbcTemplate().queryForList(
                "select * from msg_flow_log_request order by txn_code");
        assertThat(rows).hasSize(2);
        assertThat(rows).extracting(row -> row.get("txn_code"))
                .containsExactly("2102&sop", "S030030014FcyCollCrspBnkLkgQry&sop");
    }

    @Test
    void removesEveryDotFromEsfServiceCode() {
        mapping("2103", "A.B.C");
        insertSource(1L, "2103", "AAAAAAA", "T001", packet(1, 2, 3, 9132));

        service.collect(new CbsCollectForm("10.0.0.1", null, "2103", "SUCCESS"));

        assertThat(targetJdbc.getJdbcTemplate().queryForObject(
                "select txn_code from msg_flow_log_request", String.class))
                .isEqualTo("ABC&sop");
    }

    @Test
    void collectsSingleRecordByJioyno() {
        mapping("2101", "S03003001.4FcyCollCrspBnkLkgQry");
        insertSource(1L, "2101", "AAAAAAA", "T001", packet(1, 2, 3, 9132));
        insertSource(2L, "2102", "E000001", "T002", packet(4, 5, 6, 9132));
        insertSource(3L, "2101", "AAAAAAA", "T003", packet(7, 8, 9, 9132));

        CbsCollectResult result = service.collect(new CbsCollectForm("10.0.0.1", "2", "", "ALL"));

        assertThat(result.scannedRows()).isEqualTo(1);
        assertThat(result.insertedRows()).isEqualTo(1);
        assertThat(result.skippedRows()).isZero();
        assertThat(result.fallbackTranCodes()).containsExactly("2102");

        List<Map<String, Object>> rows = targetJdbc.getJdbcTemplate()
                .queryForList("select * from msg_flow_log_request");
        assertThat(rows).hasSize(1);
        assertThat(rows.get(0).get("txn_code")).isEqualTo("2102&sop");
        assertThat(rows.get(0).get("tran_teller_no")).isEqualTo("T002");
    }

    @Test
    void combinesJioynoWithResponseCategoryAndTranCodes() {
        insertSource(1L, "2101", "AAAAAAA", "T001", packet(1, 2, 3, 9132));
        insertSource(2L, "2101", "E000001", "T002", packet(4, 5, 6, 9132));
        insertSource(3L, "2102", "AAAAAAA", "T003", packet(7, 8, 9, 9132));

        assertThat(service.collect(new CbsCollectForm("10.0.0.1", "1", "2101", "SUCCESS"))
                .insertedRows()).isEqualTo(1);
        assertThat(service.collect(new CbsCollectForm("10.0.0.1", "2", "2101", "SUCCESS"))
                .insertedRows()).isZero();
        assertThat(service.collect(new CbsCollectForm("10.0.0.1", "3", "2101", "ALL"))
                .insertedRows()).isZero();
    }

    @Test
    void collectsAlphanumericTranCodeIgnoringInputCase() {
        mapping("A1B2", "Svc.A1B2");
        insertSource(1L, "A1B2", "AAAAAAA", "T001", packet(1, 2, 3, 9132));

        service.collect(new CbsCollectForm("10.0.0.1", null, "a1b2", "SUCCESS"));

        assertThat(targetJdbc.getJdbcTemplate().queryForObject(
                "select txn_code from msg_flow_log_request", String.class))
                .isEqualTo("SvcA1B2&sop");
    }

    private void mapping(String tranCode, String esfServiceCode) {
        targetJdbc.getJdbcTemplate().update(
                "insert into tp_online_service_in (tran_code, esf_service_code) values (?, ?)",
                tranCode, esfServiceCode);
    }

    private void insertSource(long jioyno, String tranCode, String responseCode,
                              String teller, byte[] message) {
        sourceJdbc.getJdbcTemplate().update(
                "insert into bjybw (jioyno, jiaoym, yycwdm, jio1gy, yuansj) values (?, ?, ?, ?, ?)",
                new Object[]{jioyno, tranCode, responseCode, teller, message},
                new int[]{Types.BIGINT, Types.CHAR, Types.CHAR, Types.CHAR, Types.BINARY});
    }

    private static byte[] packet(int part1, int part2, int part3, int days) {
        byte[] packet = new byte[64];
        writeUnsigned24(packet, 38, part1);
        writeUnsigned24(packet, 41, part2);
        writeUnsigned24(packet, 44, part3);
        packet[52] = (byte) ((days >>> 8) & 0xff);
        packet[53] = (byte) (days & 0xff);
        return packet;
    }

    private static void writeUnsigned24(byte[] data, int offset, int value) {
        data[offset] = (byte) ((value >>> 16) & 0xff);
        data[offset + 1] = (byte) ((value >>> 8) & 0xff);
        data[offset + 2] = (byte) (value & 0xff);
    }
}
