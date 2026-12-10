package com.spdb.cbs;

import com.spdb.web.PageRequestParams;
import com.spdb.web.PagedResult;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;

class CbsRecordServiceTest {

    private NamedParameterJdbcTemplate sourceJdbc;
    private NamedParameterJdbcTemplate targetJdbc;
    private CbsRecordService service;

    @BeforeEach
    void setUp() {
        DriverManagerDataSource sourceDataSource = new DriverManagerDataSource(
                "jdbc:h2:mem:cbs_record_source_" + System.nanoTime()
                        + ";MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
        DriverManagerDataSource targetDataSource = new DriverManagerDataSource(
                "jdbc:h2:mem:cbs_record_target_" + System.nanoTime()
                        + ";MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
        sourceJdbc = new NamedParameterJdbcTemplate(sourceDataSource);
        targetJdbc = new NamedParameterJdbcTemplate(targetDataSource);
        sourceJdbc.getJdbcTemplate().execute("""
                create table bjybw (
                    jioyno bigint primary key,
                    jioyrq char(8),
                    jioysj integer,
                    jiaoym char(4),
                    jio1gy char(8),
                    guiyls char(12),
                    jioyls char(12),
                    chlibz char(1),
                    yuansj binary varying(4000),
                    jyzosj decimal(9,3),
                    maczsj decimal(9,3),
                    yngyjg char(4),
                    zhngdh char(5),
                    yycwdm char(7),
                    jiluzt char(1)
                )
                """);
        targetJdbc.getJdbcTemplate().execute("""
                create table tp_online_service_in (
                    tran_code varchar(32),
                    esf_service_code varchar(200)
                )
                """);
        service = new CbsRecordService(sourceJdbc, targetJdbc, "bjybw",
                CbsRecordService.PageQuery.standard());
    }

    @Test
    void filtersByResponseCodeTranCodeDateAndTeller() {
        insert(1L, "20261201", "2101", "AAAAAAA", "T001", packet());
        insert(2L, "20261202", "2102", "E000001", "T002", packet());
        insert(3L, "20261203", "2101", null, "T001", packet());

        assertThat(service.search(all(), new PageRequestParams(1, 20)).total()).isEqualTo(3);
        assertThat(service.search(all(), new PageRequestParams(1, 20)).rows())
                .extracting(CbsRecordRow::jioyno)
                .containsExactly(3L, 2L, 1L);

        assertThat(service.search(search(null, null, null, "SUCCESS", null, null), new PageRequestParams(1, 20)).total())
                .isEqualTo(1);
        assertThat(service.search(search(null, null, null, "FAILED", null, null), new PageRequestParams(1, 20)).total())
                .isEqualTo(2);
        assertThat(service.search(search(null, null, "2101", "ALL", null, null), new PageRequestParams(1, 20)).total())
                .isEqualTo(2);
        assertThat(service.search(search("20261202", "20261203", null, "ALL", null, null), new PageRequestParams(1, 20)).total())
                .isEqualTo(2);
        assertThat(service.search(search(null, null, null, "ALL", "T001", null), new PageRequestParams(1, 20)).total())
                .isEqualTo(2);
        assertThat(service.search(search(null, null, null, "ALL", null, "G2"), new PageRequestParams(1, 20)).total())
                .isEqualTo(1);
    }

    @Test
    void treatsTranCodeCaseInsensitively() {
        mapping("a1b2", "Svc.A1B2");
        insert(1L, "20261201", "a1b2", "AAAAAAA", "T001", packet());

        assertThat(service.search(search(null, null, "A1B2", "ALL", null, null),
                new PageRequestParams(1, 20)).total()).isEqualTo(1);
        assertThat(service.detail(1L).orElseThrow().txnCodePreview()).isEqualTo("SvcA1B2&sop");
    }

    @Test
    void paginatesWithDescendingJioyno() {
        for (int index = 1; index <= 25; index++) {
            insert(index, "20261201", "2101", "AAAAAAA", "T001", packet());
        }

        PagedResult<CbsRecordRow> firstPage = service.search(all(), new PageRequestParams(1, 20));
        PagedResult<CbsRecordRow> secondPage = service.search(all(), new PageRequestParams(2, 20));

        assertThat(firstPage.rows()).hasSize(20);
        assertThat(firstPage.total()).isEqualTo(25);
        assertThat(firstPage.totalPages()).isEqualTo(2);
        assertThat(firstPage.rows().get(0).jioyno()).isEqualTo(25L);
        assertThat(secondPage.rows()).hasSize(5);
        assertThat(secondPage.rows().get(4).jioyno()).isEqualTo(1L);
    }

    @Test
    void detailReturnsFullHexAndGlobalSerial() {
        mapping("2101", "S03003001.4FcyCollCrspBnkLkgQry");
        byte[] message = packet();
        insert(1L, "20261201", "2101", "AAAAAAA", "T001", message);

        CbsRecordDetail detail = service.detail(1L).orElseThrow();

        assertThat(detail.jioyno()).isEqualTo(1L);
        assertThat(detail.jiaoym()).isEqualTo("2101");
        assertThat(detail.messageLength()).isEqualTo(64);
        assertThat(detail.globalSeqNo()).isEqualTo("00002501010003");
        assertThat(detail.globalSeqError()).isNull();
        assertThat(detail.txnCodePreview()).isEqualTo("S030030014FcyCollCrspBnkLkgQry&sop");
        assertThat(detail.hexMessage()).hasSize(128)
                .startsWith("0000")
                .doesNotContain(" ", "\n");
    }

    @Test
    void detailReportsShortMessageInsteadOfFailing() {
        insert(1L, "20261201", "2101", "AAAAAAA", "T001", new byte[10]);

        CbsRecordDetail detail = service.detail(1L).orElseThrow();

        assertThat(detail.globalSeqNo()).isNull();
        assertThat(detail.globalSeqError()).contains("系统头数据不足");
        assertThat(detail.messageLength()).isEqualTo(10);
        assertThat(detail.hexMessage()).hasSize(20)
                .doesNotContain(" ", "\n");
    }

    @Test
    void returnsMessageBytesAndEmptyForMissingRecord() {
        byte[] message = packet();
        insert(1L, "20261201", "2101", "AAAAAAA", "T001", message);

        assertThat(service.message(1L).orElseThrow()).isEqualTo(message);
        assertThat(service.message(999L)).isEmpty();
    }

    private CbsRecordSearch all() {
        return new CbsRecordSearch(null, null, null, null, "ALL", null, null, null);
    }

    private CbsRecordSearch search(String dateFrom, String dateTo, String tranCodes,
                                   String responseCategory, String tellerNo, String guiyls) {
        return new CbsRecordSearch(null, dateFrom, dateTo, tranCodes,
                responseCategory, tellerNo, guiyls, null);
    }

    private void mapping(String tranCode, String esfServiceCode) {
        targetJdbc.update("""
                insert into tp_online_service_in (tran_code, esf_service_code)
                values (:tranCode, :esfServiceCode)
                """, new MapSqlParameterSource()
                .addValue("tranCode", tranCode)
                .addValue("esfServiceCode", esfServiceCode));
    }

    private void insert(long jioyno, String jioyrq, String jiaoym, String yycwdm,
                        String jio1gy, byte[] message) {
        sourceJdbc.update("""
                insert into bjybw (
                    jioyno, jioyrq, jioysj, jiaoym, jio1gy, guiyls, jioyls,
                    chlibz, yuansj, jyzosj, maczsj, yngyjg, zhngdh, yycwdm, jiluzt
                ) values (
                    :jioyno, :jioyrq, :jioysj, :jiaoym, :jio1gy, :guiyls, :jioyls,
                    :chlibz, :yuansj, :jyzosj, :maczsj, :yngyjg, :zhngdh, :yycwdm, :jiluzt
                )
                """, new MapSqlParameterSource()
                .addValue("jioyno", jioyno)
                .addValue("jioyrq", jioyrq)
                .addValue("jioysj", 93000)
                .addValue("jiaoym", jiaoym)
                .addValue("jio1gy", jio1gy)
                .addValue("guiyls", "G" + jioyno)
                .addValue("jioyls", "J" + jioyno)
                .addValue("chlibz", "0")
                .addValue("yuansj", message)
                .addValue("jyzosj", new BigDecimal("1.234"))
                .addValue("maczsj", new BigDecimal("2.345"))
                .addValue("yngyjg", "0001")
                .addValue("zhngdh", "T0001")
                .addValue("yycwdm", yycwdm)
                .addValue("jiluzt", "0"));
    }

    private static byte[] packet() {
        byte[] packet = new byte[64];
        writeUnsigned24(packet, 38, 1);
        writeUnsigned24(packet, 41, 2);
        writeUnsigned24(packet, 44, 3);
        packet[52] = (byte) ((9132 >>> 8) & 0xff);
        packet[53] = (byte) (9132 & 0xff);
        return packet;
    }

    private static void writeUnsigned24(byte[] data, int offset, int value) {
        data[offset] = (byte) ((value >>> 16) & 0xff);
        data[offset + 1] = (byte) ((value >>> 8) & 0xff);
        data[offset + 2] = (byte) (value & 0xff);
    }
}
