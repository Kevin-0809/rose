package com.spdb.migration;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.support.JdbcTransactionManager;

import javax.sql.DataSource;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MigrationShardRunnerTest {
    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");
    private static final Clock FIXED_CLOCK = Clock.fixed(Instant.parse("2026-07-21T04:00:00Z"), SHANGHAI);

    @Test
    void tranCodeQueryStreamsRequestsFromPartitionOrderedByTxnTime() throws Exception {
        String source = Files.readString(Path.of("src/main/java/com/spdb/migration/MigrationShardRunner.java"));

        assertThat(source).contains("order by txn_time %s");
        assertThat(source).contains("ascending ? \"asc\" : \"desc\"");
        assertThat(source).doesNotContain("source_ip desc");
        assertThat(source).doesNotContain(":lastTxnTime");
        assertThat(source).contains("tranCodePartition.requestTableRef(scanDate)");
        assertThat(source).doesNotContain("order by resp.source_ip, resp.trans_id");
    }

    @Test
    void timeRangeQueryReadsRequestsOnlyWithinTxnTimeWindow() throws Exception {
        String source = Files.readString(Path.of("src/main/java/com/spdb/migration/MigrationShardRunner.java"));

        assertThat(source).doesNotContain("msg_flow_log_response");
        assertThat(source).doesNotContain("filtered_response");
        assertThat(source).contains("from msg_flow_log_request");
        assertThat(source).contains("where txn_time >= ?");
        assertThat(source).contains("and txn_time < ?");
    }

    @Test
    void tranCodeMigrationScansPerCollectionDirectionWithoutLookback() throws Exception {
        String source = Files.readString(Path.of("src/main/java/com/spdb/migration/MigrationShardRunner.java"));

        assertThat(source).doesNotContain("lookbackDays");
        assertThat(source).doesNotContain("effectiveLookbackDays");
        assertThat(source).contains("scanWindow(currentDate, collectionType, baseDate)");
        assertThat(source).contains("COLLECTION_TYPE_ACCOUNT");
    }

    @Test
    void tranCodeQueryReadsPartitionWithoutTxnTimeWindow() throws Exception {
        String source = Files.readString(Path.of("src/main/java/com/spdb/migration/MigrationShardRunner.java"));

        assertThat(source).doesNotContain("txn_time >= :timeFrom");
        assertThat(source).doesNotContain("txn_time < :timeTo");
        assertThat(source).contains("tranCodePartition.requestTableRef(scanDate)");
    }

    @Test
    void insertParameterSourcesBindMessagesAsBinaryValues() throws Exception {
        String source = Files.readString(Path.of("src/main/java/com/spdb/migration/MigrationShardRunner.java"));

        assertThat(source).contains("addValue(\"requestMessage\", row.requestMessage(), Types.BINARY)");
        assertThat(source).doesNotContain("responseMessage");
        assertThat(source).doesNotContain("BeanPropertySqlParameterSource");
    }

    private JdbcTemplate sourceJdbc;
    private JdbcTemplate targetJdbc;
    private MigrationShardRunner runner;

    @BeforeEach
    void setUp() {
        DriverManagerDataSource sourceDataSource = new DriverManagerDataSource(
                "jdbc:h2:mem:migration_shard_source;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
                "sa",
                ""
        );
        DriverManagerDataSource targetDataSource = new DriverManagerDataSource(
                "jdbc:h2:mem:migration_shard_target;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
                "sa",
                ""
        );
        sourceJdbc = new JdbcTemplate(sourceDataSource);
        targetJdbc = new JdbcTemplate(targetDataSource);
        runner = new MigrationShardRunner(
                new NamedParameterJdbcTemplate(sourceDataSource),
                new NamedParameterJdbcTemplate(targetDataSource),
                new JdbcTransactionManager(targetDataSource)
        );
        createSchema(sourceJdbc);
        createSchema(targetJdbc);
    }

    @Test
    void requestRowWithinTimeWindowMigratesRequestOnly() {
        insertSourcePair("10.0.0.1", "TXN-1", "PAY001", 1000L, 1010L);

        MigrationShardResult result = runner.run(4L, 1000L, 2000L, 100);

        assertThat(result.migratedRows()).isEqualTo(1L);
        assertThat(result.skippedRows()).isZero();
        assertThat(result.droppedRows()).isZero();

        Map<String, Object> request = targetJdbc.queryForMap("""
                select *
                from msg_flow_log_request
                where source_ip = '10.0.0.1'
                  and trans_id = 'TXN-1'
                """);
        assertThat(request.get("txn_code")).isEqualTo("PAY001");
        assertThat(request.get("txn_time")).isEqualTo(1000L);
        assertThat((byte[]) request.get("request_message"))
                .containsExactly("request-TXN-1".getBytes(StandardCharsets.UTF_8));

        assertThat(targetCount("msg_flow_log_response")).isZero();
    }

    @Test
    void sourceResponseOnlyRowIsIgnored() {
        insertSourceResponseOnly("10.0.0.2", "TXN-DROPPED", "PAY002", 1500L);

        MigrationShardResult result = runner.run(4L, 1000L, 2000L, 100);

        assertThat(result.migratedRows()).isZero();
        assertThat(result.skippedRows()).isZero();
        assertThat(result.droppedRows()).isZero();
        assertThat(targetCount("msg_flow_log_request")).isZero();
        assertThat(targetCount("msg_flow_log_response")).isZero();
    }

    @Test
    void sqlMigrationMigratesRequestsOnlyWithoutWritingResponses() {
        insertSourcePair("10.0.0.20", "TXN-SQL-PAIR", "PAY020", 1000L, 1100L);
        insertRequest(sourceJdbc, "10.0.0.21", "TXN-SQL-REQUEST-ONLY", "PAY021", 1001L);
        insertResponse(sourceJdbc, "10.0.0.22", "TXN-SQL-RESPONSE-ONLY", "PAY022", 1102L, "000000");

        MigrationShardResult result = runner.runSql(
                9L,
                """
                        select source_ip, trans_id, txn_code, txn_time, message_type,
                               request_message, global_seq_no, tran_teller_no
                        from msg_flow_log_request
                        where txn_code like 'PAY02%'
                        """,
                100
        );

        assertThat(result.migratedRows()).isEqualTo(2L);
        assertThat(result.skippedRows()).isZero();
        assertThat(result.droppedRows()).isZero();
        assertThat(targetExists("msg_flow_log_request", "10.0.0.20", "TXN-SQL-PAIR")).isTrue();
        assertThat(targetExists("msg_flow_log_request", "10.0.0.21", "TXN-SQL-REQUEST-ONLY")).isTrue();
        assertThat(targetExists("msg_flow_log_request", "10.0.0.22", "TXN-SQL-RESPONSE-ONLY")).isFalse();
        assertThat(targetCount("msg_flow_log_response")).isZero();
    }

    @Test
    void sqlMigrationSkipsRequestsAlreadyPresentInTarget() {
        insertRequest(sourceJdbc, "10.0.0.30", "TXN-SQL-EXISTING", "PAY030", 1000L);
        insertTargetRequest("10.0.0.30", "TXN-SQL-EXISTING", "PAY030", 1000L);

        MigrationShardResult result = runner.runSql(
                10L,
                """
                        select source_ip, trans_id, txn_code, txn_time, message_type,
                               request_message, global_seq_no, tran_teller_no
                        from msg_flow_log_request
                        where txn_code = 'PAY030'
                        """,
                100
        );

        assertThat(result.migratedRows()).isZero();
        assertThat(result.skippedRows()).isEqualTo(1L);
        assertThat(result.droppedRows()).isZero();
        assertThat(targetCount("msg_flow_log_request")).isEqualTo(1L);
        assertThat(targetCount("msg_flow_log_response")).isZero();
    }

    @Test
    void tranCodeMigrationTakesAtMostNRequestsPerMessageTypeFromNewestDayFirst() {
        insertServiceCode("TRAN001", "ABC.DEF");
        long today = dayStartMillis(0);
        long yesterday = dayStartMillis(-1);
        long sixDaysAgo = dayStartMillis(-6);

        insertRequest(sourceJdbc, "10.0.1.1", "BZ-TODAY", "ABCDEF&bzjson", today);
        insertRequest(sourceJdbc, "10.0.1.2", "BZ-YESTERDAY-NEW", "ABCDEF&bzjson", yesterday + 20_000L);
        insertRequest(sourceJdbc, "10.0.1.3", "BZ-YESTERDAY-OLD", "ABCDEF&bzjson", yesterday + 10_000L);
        insertRequest(sourceJdbc, "10.0.1.4", "BZ-OUTSIDE", "ABCDEF&bzjson", sixDaysAgo);
        insertRequest(sourceJdbc, "10.0.2.1", "SOP-NEW", "ABCDEF&sop", today + 20_000L);
        insertRequest(sourceJdbc, "10.0.2.2", "SOP-OLD", "ABCDEF&sop", today + 10_000L);
        insertRequest(sourceJdbc, "10.0.2.3", "SOP-NOT-TAKEN", "ABCDEF&sop", today + 5_000L);
        insertRequest(sourceJdbc, "10.0.3.1", "SOAP-TODAY", "ABCDEF&soap", today + 10_000L);
        insertRequest(sourceJdbc, "10.0.3.2", "SOAP-YESTERDAY", "ABCDEF&soap", yesterday + 10_000L);

        MigrationShardResult result = runnerWithFixedClock().runTranCode(10L, "TRAN001", 2);

        assertThat(result.migratedRows()).isEqualTo(6L);
        assertThat(result.skippedRows()).isZero();
        assertThat(result.droppedRows()).isZero();
        assertThat(result.actualScanDays()).isEqualTo(7);
        assertThat(targetExists("msg_flow_log_request", "10.0.1.1", "BZ-TODAY")).isTrue();
        assertThat(targetExists("msg_flow_log_request", "10.0.1.2", "BZ-YESTERDAY-NEW")).isTrue();
        assertThat(targetExists("msg_flow_log_request", "10.0.1.3", "BZ-YESTERDAY-OLD")).isFalse();
        assertThat(targetExists("msg_flow_log_request", "10.0.1.4", "BZ-OUTSIDE")).isFalse();
        assertThat(targetExists("msg_flow_log_request", "10.0.2.1", "SOP-NEW")).isTrue();
        assertThat(targetExists("msg_flow_log_request", "10.0.2.2", "SOP-OLD")).isTrue();
        assertThat(targetExists("msg_flow_log_request", "10.0.2.3", "SOP-NOT-TAKEN")).isFalse();
        assertThat(targetCount("msg_flow_log_request")).isEqualTo(6L);
        assertThat(targetCount("msg_flow_log_response")).isZero();
    }

    @Test
    void tranCodeMigrationUsesMappingServiceCodesWhenMappingExists() {
        insertServiceMapping("TRANMAP", "528.SVC", "CCBS.SVC");
        insertServiceCode("TRANMAP", "CATALOG.SVC");
        long today = dayStartMillis(0);
        insertRequest(sourceJdbc, "10.0.8.1", "BZ-MAPPED", "528SVC&bzjson", today);
        insertRequest(sourceJdbc, "10.0.8.2", "BZ-CATALOG", "CATALOGSVC&bzjson", today + 1_000L);

        MigrationShardResult result = runnerWithFixedClock().runTranCode(16L, "TRANMAP", 1);

        assertThat(result.migratedRows()).isEqualTo(1L);
        assertThat(targetTxnCode("msg_flow_log_request", "10.0.8.1", "BZ-MAPPED")).isEqualTo("CCBSSVC&bzjson");
        assertThat(targetExists("msg_flow_log_request", "10.0.8.2", "BZ-CATALOG")).isFalse();
        assertThat(targetCount("msg_flow_log_response")).isZero();
    }

    @Test
    void tranCodeMigrationCanConvertSopToSop2cbsp() {
        insertServiceMapping("TRANSOPCBSP", "528.SOP", "CCBS.SOP", true);
        long today = dayStartMillis(0);
        insertRequest(sourceJdbc, "10.0.8.3", "SOP-CONVERT", "528SOP&sop", today);
        insertRequest(sourceJdbc, "10.0.8.4", "BZ-UNCHANGED", "528SOP&bzjson", today + 1_000L);
        insertRequest(sourceJdbc, "10.0.8.5", "SOAP-UNCHANGED", "528SOP&soap", today + 2_000L);

        MigrationShardResult result = runnerWithFixedClock().runTranCode(26L, "TRANSOPCBSP", 1);

        assertThat(result.migratedRows()).isEqualTo(3L);
        assertThat(targetTxnCode("msg_flow_log_request", "10.0.8.3", "SOP-CONVERT"))
                .isEqualTo("CCBSSOP&sop");
        assertThat(targetJdbc.queryForObject(
                "select message_type from msg_flow_log_request where trans_id = 'SOP-CONVERT'", String.class))
                .isEqualTo("sop2cbsp");
        assertThat(targetTxnCode("msg_flow_log_request", "10.0.8.4", "BZ-UNCHANGED"))
                .isEqualTo("CCBSSOP&bzjson");
        assertThat(targetTxnCode("msg_flow_log_request", "10.0.8.5", "SOAP-UNCHANGED"))
                .isEqualTo("CCBSSOP&soap");
    }

    @Test
    void tranCodeMigrationFallsBackToOnlineServiceCodeWhenMappingIsMissing() {
        insertServiceCode("TRANCAT", "CATALOG.SVC");
        long today = dayStartMillis(0);
        insertRequest(sourceJdbc, "10.0.9.1", "BZ-CATALOG", "CATALOGSVC&bzjson", today);

        MigrationShardResult result = runnerWithFixedClock().runTranCode(17L, "TRANCAT", 1);

        assertThat(result.migratedRows()).isEqualTo(1L);
        assertThat(targetTxnCode("msg_flow_log_request", "10.0.9.1", "BZ-CATALOG")).isEqualTo("CATALOGSVC&bzjson");
    }

    @Test
    void tranCodeMigrationDoesNotIncludeSop2cbspMessageType() {
        insertServiceCode("TRANCBSP", "ABC.DEF");
        long today = dayStartMillis(0);
        insertRequest(sourceJdbc, "10.0.9.2", "SOP2CBSP", "ABCDEF&sop2cbsp", today);

        MigrationShardResult result = runnerWithFixedClock().runTranCode(19L, "TRANCBSP", 1);

        assertThat(result.migratedRows()).isZero();
        assertThat(targetExists("msg_flow_log_request", "10.0.9.2", "SOP2CBSP")).isFalse();
    }

    @Test
    void tranCodeMigrationReturnsZeroWhenServiceIsMissingAndMigratesRequestOnlyRows() {
        insertServiceCode("TRAN002", "ABC.DEF");
        insertRequest(sourceJdbc, "10.0.4.1", "REQUEST-ONLY", "ABCDEF&bzjson", dayStartMillis(0) + 1_000L);

        MigrationShardResult missingService = runnerWithFixedClock().runTranCode(11L, "UNKNOWN", 3);
        MigrationShardResult requestOnly = runnerWithFixedClock().runTranCode(12L, "TRAN002", 3);

        assertThat(missingService).isEqualTo(new MigrationShardResult(0L, 0L, 0L, 0));
        assertThat(requestOnly).isEqualTo(new MigrationShardResult(1L, 0L, 0L, 1));
        assertThat(targetCount("msg_flow_log_request")).isEqualTo(1L);
        assertThat(targetCount("msg_flow_log_response")).isZero();
    }

    @Test
    void tranCodeMigrationBackfillsFromEarlierDaysWhenNewestCandidateIsAlreadyMigrated() {
        insertServiceCode("TRAN003", "ABC.DEF");
        long today = dayStartMillis(0);
        long yesterday = dayStartMillis(-1);
        insertRequest(sourceJdbc, "10.0.5.1", "BZ-EXISTING", "ABCDEF&bzjson", today + 10_000L);
        insertRequest(sourceJdbc, "10.0.5.2", "BZ-TODAY-NEW", "ABCDEF&bzjson", today + 9_000L);
        insertRequest(sourceJdbc, "10.0.5.3", "BZ-YESTERDAY-NEW", "ABCDEF&bzjson", yesterday + 10_000L);
        insertTargetRequest("10.0.5.1", "BZ-EXISTING", "ABCDEF&bzjson", today + 10_000L);

        MigrationShardResult result = runnerWithFixedClock().runTranCode(13L, "TRAN003", 2);

        assertThat(result.migratedRows()).isEqualTo(2L);
        assertThat(result.skippedRows()).isEqualTo(1L);
        assertThat(result.actualScanDays()).isEqualTo(2);
        assertThat(targetExists("msg_flow_log_request", "10.0.5.2", "BZ-TODAY-NEW")).isTrue();
        assertThat(targetExists("msg_flow_log_request", "10.0.5.3", "BZ-YESTERDAY-NEW")).isTrue();
    }

    @Test
    void tranCodeMigrationScansBackToEarliestRequestDate() {
        insertServiceCode("TRANALL", "ABC.DEF");
        long earliestDay = dayStartMillis(-20);
        long historicalDay = dayStartMillis(-14);
        insertRequest(sourceJdbc, "10.0.10.1", "BZ-EARLIEST", "ABCDEF&bzjson", earliestDay);
        insertRequest(sourceJdbc, "10.0.10.2", "BZ-HISTORICAL", "ABCDEF&bzjson", historicalDay);

        MigrationShardResult result = runnerWithFixedClock().runTranCode(
                18L,
                "TRANALL",
                1
        );

        assertThat(result.migratedRows()).isEqualTo(1L);
        assertThat(result.actualScanDays()).isEqualTo(21);
        assertThat(targetExists("msg_flow_log_request", "10.0.10.2", "BZ-HISTORICAL")).isTrue();
    }

    @Test
    void tranCodeMigrationReadsWholeCurrentDayPartition() {
        insertServiceCode("TRAN005", "ABC.DEF");
        long today = dayStartMillis(0);
        insertRequest(sourceJdbc, "10.0.7.1", "FUTURE", "ABCDEF&bzjson", today + 13 * 60 * 60 * 1000L);
        insertRequest(sourceJdbc, "10.0.7.2", "CURRENT", "ABCDEF&bzjson", today + 11 * 60 * 60 * 1000L);

        MigrationShardResult result = runnerWithFixedClock().runTranCode(15L, "TRAN005", 1);

        assertThat(result.migratedRows()).isEqualTo(1L);
        assertThat(result.actualScanDays()).isEqualTo(1);
        assertThat(targetExists("msg_flow_log_request", "10.0.7.1", "FUTURE")).isTrue();
        assertThat(targetExists("msg_flow_log_request", "10.0.7.2", "CURRENT")).isFalse();
    }

    @Test
    void queryCollectionScansPastFromBaseDateOnly() {
        insertServiceCode("TRANNEAR", "ABC.DEF");
        long base = dayStartMillis(-2);
        insertRequest(sourceJdbc, "10.0.11.1", "BASE", "ABCDEF&bzjson", base);
        insertRequest(sourceJdbc, "10.0.11.2", "AFTER", "ABCDEF&bzjson", dayStartMillis(-1));
        insertRequest(sourceJdbc, "10.0.11.3", "BEFORE", "ABCDEF&bzjson", dayStartMillis(-3));

        MigrationShardResult result = runnerWithFixedClock().runTranCode(
                20L, "TRANNEAR", 2, MigrationTranCodeCommandForm.COLLECTION_TYPE_QUERY,
                LocalDate.now(FIXED_CLOCK).minusDays(2));

        assertThat(result.migratedRows()).isEqualTo(2L);
        assertThat(targetExists("msg_flow_log_request", "10.0.11.1", "BASE")).isTrue();
        assertThat(targetExists("msg_flow_log_request", "10.0.11.3", "BEFORE")).isTrue();
        assertThat(targetExists("msg_flow_log_request", "10.0.11.2", "AFTER")).isFalse();
    }

    @Test
    void accountCollectionScansFutureFromBaseDateOnly() {
        insertServiceCode("TRANACCT", "ABC.DEF");
        long base = dayStartMillis(-2);
        insertRequest(sourceJdbc, "10.0.13.1", "BASE", "ABCDEF&bzjson", base);
        insertRequest(sourceJdbc, "10.0.13.2", "AFTER", "ABCDEF&bzjson", dayStartMillis(-1));
        insertRequest(sourceJdbc, "10.0.13.3", "BEFORE", "ABCDEF&bzjson", dayStartMillis(-3));

        MigrationShardResult result = runnerWithFixedClock().runTranCode(
                23L, "TRANACCT", 3, MigrationTranCodeCommandForm.COLLECTION_TYPE_ACCOUNT,
                LocalDate.now(FIXED_CLOCK).minusDays(2));

        assertThat(result.migratedRows()).isEqualTo(2L);
        assertThat(targetExists("msg_flow_log_request", "10.0.13.1", "BASE")).isTrue();
        assertThat(targetExists("msg_flow_log_request", "10.0.13.2", "AFTER")).isTrue();
        assertThat(targetExists("msg_flow_log_request", "10.0.13.3", "BEFORE")).isFalse();
    }

    @Test
    void tranCodeMigrationOrdersPastDatesByTxnTimeDescending() {
        insertServiceCode("TRANPAST", "ABC.DEF");
        insertRequest(sourceJdbc, "10.0.20.1", "PAST-EARLY", "ABCDEF&bzjson", dayStartMillis(-3) + 9 * 60 * 60 * 1000L);
        insertRequest(sourceJdbc, "10.0.20.2", "PAST-LATE", "ABCDEF&bzjson", dayStartMillis(-3) + 11 * 60 * 60 * 1000L);

        MigrationShardResult result = runnerWithFixedClock().runTranCode(
                30L, "TRANPAST", 1, MigrationTranCodeCommandForm.COLLECTION_TYPE_QUERY,
                LocalDate.now(FIXED_CLOCK).minusDays(2));

        assertThat(result.migratedRows()).isEqualTo(1L);
        assertThat(targetExists("msg_flow_log_request", "10.0.20.2", "PAST-LATE")).isTrue();
        assertThat(targetExists("msg_flow_log_request", "10.0.20.1", "PAST-EARLY")).isFalse();
    }

    @Test
    void tranCodeMigrationOrdersFutureDatesByTxnTimeAscending() {
        insertServiceCode("TRANFUTR", "ABC.DEF");
        insertRequest(sourceJdbc, "10.0.21.1", "FUTURE-EARLY", "ABCDEF&bzjson", dayStartMillis(-1) + 9 * 60 * 60 * 1000L);
        insertRequest(sourceJdbc, "10.0.21.2", "FUTURE-LATE", "ABCDEF&bzjson", dayStartMillis(-1) + 11 * 60 * 60 * 1000L);

        MigrationShardResult result = runnerWithFixedClock().runTranCode(
                31L, "TRANFUTR", 1, MigrationTranCodeCommandForm.COLLECTION_TYPE_ACCOUNT,
                LocalDate.now(FIXED_CLOCK).minusDays(2));

        assertThat(result.migratedRows()).isEqualTo(1L);
        assertThat(targetExists("msg_flow_log_request", "10.0.21.1", "FUTURE-EARLY")).isTrue();
        assertThat(targetExists("msg_flow_log_request", "10.0.21.2", "FUTURE-LATE")).isFalse();
    }

    @Test
    void tranCodeMigrationOrdersBaseDateByTxnTimeAscending() {
        insertServiceCode("TRANBASE", "ABC.DEF");
        insertRequest(sourceJdbc, "10.0.22.1", "BASE-EARLY", "ABCDEF&bzjson", dayStartMillis(-2) + 9 * 60 * 60 * 1000L);
        insertRequest(sourceJdbc, "10.0.22.2", "BASE-LATE", "ABCDEF&bzjson", dayStartMillis(-2) + 11 * 60 * 60 * 1000L);

        MigrationShardResult result = runnerWithFixedClock().runTranCode(
                32L, "TRANBASE", 1, MigrationTranCodeCommandForm.COLLECTION_TYPE_QUERY,
                LocalDate.now(FIXED_CLOCK).minusDays(2));

        assertThat(result.migratedRows()).isEqualTo(1L);
        assertThat(targetExists("msg_flow_log_request", "10.0.22.1", "BASE-EARLY")).isTrue();
        assertThat(targetExists("msg_flow_log_request", "10.0.22.2", "BASE-LATE")).isFalse();
    }

    @Test
    void tranCodeMigrationSkipsMissingPartition() {
        insertServiceCode("TRANMISS", "ABC.DEF");
        long today = dayStartMillis(0);
        long yesterday = dayStartMillis(-1);
        insertRequest(sourceJdbc, "10.0.12.1", "TODAY", "ABCDEF&bzjson", today + 1_000L);
        insertRequest(sourceJdbc, "10.0.12.2", "YESTERDAY", "ABCDEF&bzjson", yesterday + 1_000L);
        H2TranCodeSourcePartition partition = new H2TranCodeSourcePartition();
        partition.missingDates.add(LocalDate.now(FIXED_CLOCK).minusDays(1));

        MigrationShardResult result = runnerWithFixedClock(partition).runTranCode(21L, "TRANMISS", 5);

        assertThat(result.migratedRows()).isEqualTo(1L);
        assertThat(targetExists("msg_flow_log_request", "10.0.12.1", "TODAY")).isTrue();
        assertThat(targetExists("msg_flow_log_request", "10.0.12.2", "YESTERDAY")).isFalse();
    }

    @Test
    void tranCodeMigrationTakesSingleBatchPerPartitionWithoutKeysetBackfill() {
        insertServiceCode("TRANKEY", "ABC.DEF");
        long txnTime = dayStartMillis(0) + 5_000L;
        insertRequest(sourceJdbc, "10.0.13.1", "K1", "ABCDEF&bzjson", txnTime);
        insertRequest(sourceJdbc, "10.0.13.1", "K2", "ABCDEF&bzjson", txnTime + 1_000L);
        insertRequest(sourceJdbc, "10.0.13.1", "K3", "ABCDEF&bzjson", txnTime + 2_000L);
        insertTargetRequest("10.0.13.1", "K3", "ABCDEF&bzjson", txnTime + 2_000L);

        MigrationShardResult result = runnerWithFixedClock().runTranCode(22L, "TRANKEY", 1);

        assertThat(result.migratedRows()).isZero();
        assertThat(result.skippedRows()).isEqualTo(1L);
        assertThat(targetExists("msg_flow_log_request", "10.0.13.1", "K2")).isFalse();
    }

    @Test
    void partitionNamesFollowNaturalDateRule() {
        assertThat(JdbcTranCodeSourcePartition.partitionName(LocalDate.of(2026, 9, 11))).isEqualTo("p20260911");
        JdbcTranCodeSourcePartition partition = new JdbcTranCodeSourcePartition(new NamedParameterJdbcTemplate(sourceJdbc));

        assertThat(partition.requestTableRef(LocalDate.of(2026, 9, 11)))
                .matches("[A-Za-z_]+\\.msg_flow_log_request partition\\(p20260911\\)");
    }

    @Test
    void partitionLookupUsesOpenGaussPartitionCatalogAndConnectionSchema() throws Exception {
        String source = Files.readString(Path.of("src/main/java/com/spdb/migration/JdbcTranCodeSourcePartition.java"));

        assertThat(source).contains("pg_partition");
        assertThat(source).contains("part.parttype = 'p'");
        assertThat(source).contains("current_schema()");
        assertThat(source).contains("REQUEST_TABLE = \"msg_flow_log_request\"");
        assertThat(source).doesNotContain("SCHEMA_NAME = \"");
        assertThat(source).doesNotContain("from pg_inherits");
    }

    @Test
    void batchServiceCodeMappingLoadsAllCodesWithFallback() {
        insertServiceMapping("TRANMAP", "528.SVC", "CCBS.SVC");
        insertServiceCode("TRANCAT", "CATALOG.SVC");

        Map<String, List<MigrationShardRunner.ServiceCodeMapping>> mappings =
                runnerWithFixedClock().loadTranCodeMappings(List.of("TRANMAP", "TRANCAT", "UNKNOWN"));

        assertThat(mappings.get("TRANMAP")).singleElement()
                .extracting(MigrationShardRunner.ServiceCodeMapping::lookupServiceCode,
                        MigrationShardRunner.ServiceCodeMapping::targetServiceCode)
                .containsExactly("528SVC", "CCBSSVC");
        assertThat(mappings.get("TRANCAT")).singleElement()
                .extracting(MigrationShardRunner.ServiceCodeMapping::lookupServiceCode,
                        MigrationShardRunner.ServiceCodeMapping::targetServiceCode)
                .containsExactly("CATALOGSVC", "CATALOGSVC");
        assertThat(mappings.get("UNKNOWN")).isEmpty();
    }

    @Test
    void mappingWithBlankServiceCodeFallsBackToOnlineServiceCode() {
        insertServiceMapping("TRANBLANK", "   ", "   ");
        insertServiceCode("TRANBLANK", "CATALOG.SVC");
        insertRequest(sourceJdbc, "10.0.15.1", "BZ-BLANK", "CATALOGSVC&bzjson", dayStartMillis(0));

        MigrationShardResult result = runnerWithFixedClock().runTranCode(24L, "TRANBLANK", 1);

        assertThat(result.migratedRows()).isEqualTo(1L);
        assertThat(targetTxnCode("msg_flow_log_request", "10.0.15.1", "BZ-BLANK")).isEqualTo("CATALOGSVC&bzjson");
    }

    @Test
    void tranCodeMigrationStopsWhenCancellationRequested() {
        insertServiceCode("TRANCANCEL", "ABC.DEF");
        insertRequest(sourceJdbc, "10.0.16.1", "CANCEL", "ABCDEF&bzjson", dayStartMillis(0) + 1_000L);

        MigrationShardResult result = runnerWithFixedClock().runTranCode(
                25L, "TRANCANCEL", 5, null, null, null, () -> true);

        assertThat(result.migratedRows()).isZero();
        assertThat(targetCount("msg_flow_log_request")).isZero();
    }

    @Test
    void requestTimeWindowIsHalfOpen() {
        insertRequest(sourceJdbc, "10.0.0.7", "TXN-AT-FROM", "PAY007", 1000L);
        insertRequest(sourceJdbc, "10.0.0.8", "TXN-AT-TO", "PAY008", 2000L);

        MigrationShardResult result = runner.run(4L, 1000L, 2000L, 100);

        assertThat(result.migratedRows()).isEqualTo(1L);
        assertThat(result.skippedRows()).isZero();
        assertThat(result.droppedRows()).isZero();
        assertThat(targetExists("msg_flow_log_request", "10.0.0.7", "TXN-AT-FROM")).isTrue();
        assertThat(targetExists("msg_flow_log_request", "10.0.0.8", "TXN-AT-TO")).isFalse();
        assertThat(targetCount("msg_flow_log_response")).isZero();
    }

    @Test
    void requestRowIsSkippedIfTargetRequestAlreadyContainsKey() {
        insertSourcePair("10.0.0.3", "TXN-SKIP-REQUEST", "PAY003", 1000L, 1100L);
        insertTargetRequest("10.0.0.3", "TXN-SKIP-REQUEST", "EXISTING", 900L);

        MigrationShardResult result = runner.run(4L, 1000L, 2000L, 100);

        assertThat(result.migratedRows()).isZero();
        assertThat(result.skippedRows()).isEqualTo(1L);
        assertThat(result.droppedRows()).isZero();
        assertThat(targetCount("msg_flow_log_request")).isEqualTo(1L);
        assertThat(targetCount("msg_flow_log_response")).isZero();
    }

    @Test
    void requestRowMigratesEvenIfTargetResponseAlreadyContainsKey() {
        insertSourcePair("10.0.0.4", "TXN-SKIP-RESPONSE", "PAY004", 1000L, 1100L);
        insertTargetResponse("10.0.0.4", "TXN-SKIP-RESPONSE", "EXISTING", 900L);

        MigrationShardResult result = runner.run(4L, 1000L, 2000L, 100);

        assertThat(result.migratedRows()).isEqualTo(1L);
        assertThat(result.skippedRows()).isZero();
        assertThat(result.droppedRows()).isZero();
        assertThat(targetExists("msg_flow_log_request", "10.0.0.4", "TXN-SKIP-RESPONSE")).isTrue();
        assertThat(targetCount("msg_flow_log_response")).isEqualTo(1L);
    }

    @Test
    void duplicateSourceKeyInSameBatchIsSkippedAfterFirstInsert() {
        insertRequest(sourceJdbc, "10.0.0.13", "TXN-DUPLICATE", "PAY013", 1000L);
        insertRequest(sourceJdbc, "10.0.0.13", "TXN-DUPLICATE", "PAY013", 1100L);

        MigrationShardResult result = runner.run(4L, 1000L, 2000L, 10);

        assertThat(result.migratedRows()).isEqualTo(1L);
        assertThat(result.skippedRows()).isEqualTo(1L);
        assertThat(targetCount("msg_flow_log_request")).isEqualTo(1L);
        assertThat(targetCount("msg_flow_log_response")).isZero();
    }

    @Test
    void duplicateSourceKeyAcrossFlushesIsSkippedAfterFirstCommit() {
        insertRequest(sourceJdbc, "10.0.0.14", "TXN-DUPLICATE-FLUSH", "PAY014", 1000L);
        insertRequest(sourceJdbc, "10.0.0.14", "TXN-DUPLICATE-FLUSH", "PAY014", 1100L);

        MigrationShardResult result = runner.run(4L, 1000L, 2000L, 1);

        assertThat(result.migratedRows()).isEqualTo(1L);
        assertThat(result.skippedRows()).isEqualTo(1L);
        assertThat(targetCount("msg_flow_log_request")).isEqualTo(1L);
        assertThat(targetCount("msg_flow_log_response")).isZero();
    }

    @Test
    void sourceStreamingUsesFetchSizeAndDisablesAutocommit() {
        DriverManagerDataSource rawSourceDataSource = new DriverManagerDataSource(
                "jdbc:h2:mem:migration_shard_fetch_size_source;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
                "sa",
                ""
        );
        DriverManagerDataSource rawTargetDataSource = new DriverManagerDataSource(
                "jdbc:h2:mem:migration_shard_fetch_size_target;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
                "sa",
                ""
        );
        List<Integer> fetchSizes = new ArrayList<>();
        List<Boolean> autoCommitValues = new ArrayList<>();
        DataSource recordingSourceDataSource = recordingSourceDataSource(rawSourceDataSource, fetchSizes, autoCommitValues);
        sourceJdbc = new JdbcTemplate(rawSourceDataSource);
        targetJdbc = new JdbcTemplate(rawTargetDataSource);
        runner = new MigrationShardRunner(
                new NamedParameterJdbcTemplate(recordingSourceDataSource),
                new NamedParameterJdbcTemplate(rawTargetDataSource),
                new JdbcTransactionManager(rawTargetDataSource)
        );
        createSchema(sourceJdbc);
        createSchema(targetJdbc);
        insertSourcePair("10.0.0.9", "TXN-FETCH-SIZE", "PAY009", 1000L, 1100L);

        runner.run(4L, 1000L, 2000L, 2);

        assertThat(fetchSizes).contains(2);
        assertThat(autoCommitValues).containsExactly(false, true);
    }

    @Test
    void targetBlobColumnsAreBoundAsBinaryValues() {
        DriverManagerDataSource rawSourceDataSource = new DriverManagerDataSource(
                "jdbc:h2:mem:migration_shard_blob_source;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
                "sa",
                ""
        );
        DriverManagerDataSource rawTargetDataSource = new DriverManagerDataSource(
                "jdbc:h2:mem:migration_shard_blob_target;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
                "sa",
                ""
        );
        List<Object> boundValues = new ArrayList<>();
        DataSource recordingTargetDataSource = recordingTargetDataSource(rawTargetDataSource, boundValues);
        sourceJdbc = new JdbcTemplate(rawSourceDataSource);
        targetJdbc = new JdbcTemplate(rawTargetDataSource);
        runner = new MigrationShardRunner(
                new NamedParameterJdbcTemplate(rawSourceDataSource),
                new NamedParameterJdbcTemplate(recordingTargetDataSource),
                new JdbcTransactionManager(recordingTargetDataSource)
        );
        createSchema(sourceJdbc);
        createSchema(targetJdbc);
        insertSourcePair("10.0.0.15", "TXN-BLOB", "PAY015", 1000L, 1100L);

        runner.run(4L, 1000L, 2000L, 100);

        assertThat(boundValues).contains("request-TXN-BLOB".getBytes(StandardCharsets.UTF_8));
        assertThat(boundValues).doesNotContain("response-TXN-BLOB".getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void committedBatchesAreRetriedAsSkipsWhenLaterBatchFails() {
        insertRequest(sourceJdbc, "10.0.0.10", "TXN-BATCH-1A", "PAY010", 1000L);
        insertRequest(sourceJdbc, "10.0.0.11", "TXN-BATCH-1B", "PAY011", 1001L);
        insertRequest(sourceJdbc, "10.0.0.12", "TXN-BATCH-2-FAIL", "PAY012", 1002L);
        targetJdbc.execute("alter table msg_flow_log_request add constraint fail_late_request_seq check (global_seq_no <> 'FAIL')");
        sourceJdbc.update("""
                update msg_flow_log_request
                set global_seq_no = 'FAIL'
                where source_ip = ?
                  and trans_id = ?
                """, "10.0.0.12", "TXN-BATCH-2-FAIL");

        assertThatThrownBy(() -> runner.run(4L, 1000L, 2000L, 2))
                .isInstanceOf(DataAccessException.class);

        assertThat(targetExists("msg_flow_log_request", "10.0.0.10", "TXN-BATCH-1A")).isTrue();
        assertThat(targetExists("msg_flow_log_request", "10.0.0.11", "TXN-BATCH-1B")).isTrue();
        assertThat(targetExists("msg_flow_log_request", "10.0.0.12", "TXN-BATCH-2-FAIL")).isFalse();

        sourceJdbc.update("""
                update msg_flow_log_request
                set global_seq_no = 'GLOBAL-TXN-BATCH-2-FAIL'
                where source_ip = ?
                  and trans_id = ?
                """, "10.0.0.12", "TXN-BATCH-2-FAIL");
        MigrationShardResult retryResult = runner.run(4L, 1000L, 2000L, 2);

        assertThat(retryResult.migratedRows()).isEqualTo(1L);
        assertThat(retryResult.skippedRows()).isEqualTo(2L);
        assertThat(targetCount("msg_flow_log_request")).isEqualTo(3L);
        assertThat(targetCount("msg_flow_log_response")).isZero();
    }

    @Test
    void targetWritesRollbackWholeBatchWhenInsertFails() {
        insertRequest(sourceJdbc, "10.0.0.5", "TXN-OK-IN-FAILED-BATCH", "PAY005", 1000L);
        insertRequest(sourceJdbc, "10.0.0.6", "TXN-FAIL-IN-BATCH", "PAY006", 1001L);
        targetJdbc.execute("alter table msg_flow_log_request add constraint fail_request_seq check (global_seq_no <> 'FAIL')");
        sourceJdbc.update("""
                update msg_flow_log_request
                set global_seq_no = 'FAIL'
                where source_ip = ?
                  and trans_id = ?
                """, "10.0.0.6", "TXN-FAIL-IN-BATCH");

        assertThatThrownBy(() -> runner.run(4L, 1000L, 2000L, 2))
                .isInstanceOf(DataAccessException.class);

        assertThat(targetCount("msg_flow_log_request")).isZero();
        assertThat(targetCount("msg_flow_log_response")).isZero();
    }

    private void createSchema(JdbcTemplate jdbc) {
        jdbc.execute("drop table if exists msg_flow_log_request");
        jdbc.execute("drop table if exists msg_flow_log_response");
        jdbc.execute("drop table if exists tp_online_service_in");
        jdbc.execute("drop table if exists ana_tran_code_service_mapping");
        jdbc.execute("""
                create table msg_flow_log_request (
                    source_ip varchar(64) not null,
                    trans_id varchar(64) not null,
                    txn_code varchar(64) not null,
                    txn_time bigint not null,
                    message_type varchar(32),
                    request_message bytea,
                    global_seq_no varchar(64),
                    tran_teller_no varchar(32)
                )
                """);
        jdbc.execute("""
                create table tp_online_service_in (
                    tran_code varchar(64) not null,
                    esf_service_code varchar(128) not null
                )
                """);
        jdbc.execute("""
                create table ana_tran_code_service_mapping (
                    mapping_id bigint generated by default as identity primary key,
                    tran_code varchar(32) not null,
                    "528_service_code" varchar(200) not null,
                    ccbs_service_code varchar(200) not null,
                    sop_to_sop2cbsp boolean not null default false
                )
                """);
        jdbc.execute("""
                create table msg_flow_log_response (
                    source_ip varchar(64) not null,
                    trans_id varchar(64) not null,
                    txn_code varchar(64) not null,
                    response_time bigint,
                    message_type varchar(32),
                    response_message bytea,
                    return_code varchar(32),
                    return_msg varchar(512)
                )
                """);
    }

    private MigrationShardRunner runnerWithFixedClock() {
        return runnerWithFixedClock(new H2TranCodeSourcePartition());
    }

    private MigrationShardRunner runnerWithFixedClock(TranCodeSourcePartition tranCodePartition) {
        return new MigrationShardRunner(
                new NamedParameterJdbcTemplate(sourceJdbc),
                new NamedParameterJdbcTemplate(targetJdbc),
                new JdbcTransactionManager(targetJdbc.getDataSource()),
                FIXED_CLOCK,
                tranCodePartition
        );
    }

    private class H2TranCodeSourcePartition implements TranCodeSourcePartition {
        private final java.util.Set<LocalDate> missingDates = new java.util.HashSet<>();

        @Override
        public String requestTableRef(LocalDate date) {
            long dayFrom = date.atStartOfDay(SHANGHAI).toInstant().toEpochMilli();
            long dayTo = date.plusDays(1).atStartOfDay(SHANGHAI).toInstant().toEpochMilli();
            return "(select * from msg_flow_log_request where txn_time >= " + dayFrom + " and txn_time < " + dayTo + ") part";
        }

        @Override
        public boolean exists(LocalDate date) {
            return !missingDates.contains(date);
        }

        @Override
        public LocalDate earliestPartitionDate() {
            Long earliestTime = sourceJdbc.queryForObject("select min(txn_time) from msg_flow_log_request", Long.class);
            if (earliestTime == null) {
                return null;
            }
            return Instant.ofEpochMilli(earliestTime).atZone(SHANGHAI).toLocalDate();
        }
    }

    private long dayStartMillis(int dayOffset) {
        return LocalDate.now(FIXED_CLOCK).plusDays(dayOffset).atStartOfDay(SHANGHAI).toInstant().toEpochMilli();
    }

    private void insertServiceCode(String tranCode, String serviceCode) {
        targetJdbc.update("insert into tp_online_service_in (tran_code, esf_service_code) values (?, ?)", tranCode, serviceCode);
    }

    private void insertServiceMapping(String tranCode, String service528Code, String ccbsServiceCode) {
        insertServiceMapping(tranCode, service528Code, ccbsServiceCode, false);
    }

    private void insertServiceMapping(String tranCode, String service528Code, String ccbsServiceCode,
                                      boolean sopToSop2cbsp) {
        targetJdbc.update("""
                insert into ana_tran_code_service_mapping (tran_code, "528_service_code", ccbs_service_code, sop_to_sop2cbsp)
                values (?, ?, ?, ?)
                """, tranCode, service528Code, ccbsServiceCode, sopToSop2cbsp);
    }

    private void insertSourcePair(String sourceIp, String transId, String txnCode, long txnTime, long responseTime) {
        insertRequest(sourceJdbc, sourceIp, transId, txnCode, txnTime);
        insertResponse(sourceJdbc, sourceIp, transId, txnCode, responseTime, "000000");
    }

    private void insertSourceResponseOnly(String sourceIp, String transId, String txnCode, long responseTime) {
        insertResponse(sourceJdbc, sourceIp, transId, txnCode, responseTime, "000000");
    }

    private void insertTargetRequest(String sourceIp, String transId, String txnCode, long txnTime) {
        insertRequest(targetJdbc, sourceIp, transId, txnCode, txnTime);
    }

    private void insertTargetResponse(String sourceIp, String transId, String txnCode, long responseTime) {
        insertResponse(targetJdbc, sourceIp, transId, txnCode, responseTime, "000000");
    }

    private void insertRequest(JdbcTemplate jdbc, String sourceIp, String transId, String txnCode, long txnTime) {
        jdbc.update("""
                insert into msg_flow_log_request (
                    source_ip, trans_id, txn_code, txn_time, message_type,
                    request_message, global_seq_no, tran_teller_no
                ) values (?, ?, ?, ?, ?, ?, ?, ?)
                """,
                sourceIp,
                transId,
                txnCode,
                txnTime,
                "JSON",
                ("request-" + transId).getBytes(StandardCharsets.UTF_8),
                "GLOBAL-" + transId,
                "TELLER01"
        );
    }

    private void insertResponse(JdbcTemplate jdbc,
                                String sourceIp,
                                String transId,
                                String txnCode,
                                long responseTime,
                                String returnCode) {
        jdbc.update("""
                insert into msg_flow_log_response (
                    source_ip, trans_id, txn_code, response_time, message_type,
                    response_message, return_code, return_msg
                ) values (?, ?, ?, ?, ?, ?, ?, ?)
                """,
                sourceIp,
                transId,
                txnCode,
                responseTime,
                "JSON",
                ("response-" + transId).getBytes(StandardCharsets.UTF_8),
                returnCode,
                "success"
        );
    }

    private long targetCount(String tableName) {
        Long count = targetJdbc.queryForObject("select count(*) from " + tableName, Long.class);
        return count == null ? 0L : count;
    }

    private boolean targetExists(String tableName, String sourceIp, String transId) {
        Long count = targetJdbc.queryForObject(
                "select count(*) from " + tableName + " where source_ip = ? and trans_id = ?",
                Long.class,
                sourceIp,
                transId
        );
        return count != null && count > 0L;
    }

    private String targetTxnCode(String tableName, String sourceIp, String transId) {
        return targetJdbc.queryForObject(
                "select txn_code from " + tableName + " where source_ip = ? and trans_id = ?",
                String.class,
                sourceIp,
                transId
        );
    }

    private DataSource recordingSourceDataSource(DataSource delegate,
                                                 List<Integer> fetchSizes,
                                                 List<Boolean> autoCommitValues) {
        return (DataSource) Proxy.newProxyInstance(
                DataSource.class.getClassLoader(),
                new Class<?>[]{DataSource.class},
                (proxy, method, args) -> {
                    Object result = method.invoke(delegate, args);
                    if (result instanceof Connection connection) {
                        return recordingConnection(connection, fetchSizes, autoCommitValues);
                    }
                    return result;
                }
        );
    }

    private DataSource recordingTargetDataSource(DataSource delegate, List<Object> boundValues) {
        return (DataSource) Proxy.newProxyInstance(
                DataSource.class.getClassLoader(),
                new Class<?>[]{DataSource.class},
                (proxy, method, args) -> {
                    Object result = method.invoke(delegate, args);
                    if (result instanceof Connection connection) {
                        return recordingTargetConnection(connection, boundValues);
                    }
                    return result;
                }
        );
    }

    private Connection recordingConnection(Connection delegate,
                                           List<Integer> fetchSizes,
                                           List<Boolean> autoCommitValues) {
        return (Connection) Proxy.newProxyInstance(
                Connection.class.getClassLoader(),
                new Class<?>[]{Connection.class},
                (proxy, method, args) -> {
                    if ("setAutoCommit".equals(method.getName())) {
                        autoCommitValues.add((Boolean) args[0]);
                    }
                    Object result = method.invoke(delegate, args);
                    if (result instanceof PreparedStatement statement) {
                        return recordingPreparedStatement(statement, fetchSizes);
                    }
                    return result;
                }
        );
    }

    private PreparedStatement recordingPreparedStatement(PreparedStatement delegate, List<Integer> fetchSizes) {
        return recordingPreparedStatement(delegate, fetchSizes, null);
    }

    private Connection recordingTargetConnection(Connection delegate, List<Object> boundValues) {
        return (Connection) Proxy.newProxyInstance(
                Connection.class.getClassLoader(),
                new Class<?>[]{Connection.class},
                (proxy, method, args) -> {
                    Object result = method.invoke(delegate, args);
                    if (result instanceof PreparedStatement statement) {
                        return recordingPreparedStatement(statement, null, boundValues);
                    }
                    return result;
                }
        );
    }

    private PreparedStatement recordingPreparedStatement(PreparedStatement delegate,
                                                         List<Integer> fetchSizes,
                                                         List<Object> boundValues) {
        return (PreparedStatement) Proxy.newProxyInstance(
                PreparedStatement.class.getClassLoader(),
                new Class<?>[]{PreparedStatement.class},
                (proxy, method, args) -> {
                    if ("setFetchSize".equals(method.getName()) && fetchSizes != null) {
                        fetchSizes.add((Integer) args[0]);
                    } else if (method.getName().startsWith("set") && args != null && args.length >= 2 && boundValues != null) {
                        Object value = args[1];
                        boundValues.add(value instanceof byte[] bytes ? Arrays.copyOf(bytes, bytes.length) : value);
                    }
                    try {
                        return method.invoke(delegate, args);
                    } catch (ReflectiveOperationException ex) {
                        Throwable cause = ex.getCause();
                        if (cause instanceof SQLException sqlException) {
                            throw sqlException;
                        }
                        throw ex;
                    }
                }
        );
    }
}
