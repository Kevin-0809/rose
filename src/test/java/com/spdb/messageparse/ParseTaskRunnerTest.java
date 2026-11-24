package com.spdb.messageparse;

import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ParseTaskRunnerTest {

    private JdbcDataSource dataSource;
    private NamedParameterJdbcTemplate jdbc;

    @BeforeEach
    void setUp() {
        dataSource = new JdbcDataSource();
        dataSource.setURL("jdbc:h2:mem:parse-task-runner-" + System.nanoTime() + ";DB_CLOSE_DELAY=-1");
        jdbc = new NamedParameterJdbcTemplate(dataSource);
        jdbc.getJdbcTemplate().execute("drop table if exists ana_tran_code_service_mapping");
        jdbc.getJdbcTemplate().execute("drop table if exists ana_tran_catalog");
        jdbc.getJdbcTemplate().execute("""
                create table ana_tran_code_service_mapping (
                    mapping_id bigint primary key,
                    "528_service_code" varchar(50),
                    tran_code varchar(50)
                )
                """);
        jdbc.getJdbcTemplate().execute("""
                create table ana_tran_catalog (
                    catalog_id bigint primary key,
                    service_code varchar(50),
                    tran_code varchar(50)
                )
                """);
    }

    @AfterEach
    void tearDown() {
        jdbc.getJdbcTemplate().execute("drop table if exists ana_tran_code_service_mapping");
        jdbc.getJdbcTemplate().execute("drop table if exists ana_tran_catalog");
        jdbc.getJdbcTemplate().execute("shutdown");
    }

    @Test
    void loadCatalogPrioritizesMappingsAndAddsCatalogOnlyServices() {
        jdbc.getJdbcTemplate().update("insert into ana_tran_code_service_mapping "
                + "(mapping_id, \"528_service_code\", tran_code) values (1, 'SVC-MAPPED', 'MAP1')");
        jdbc.getJdbcTemplate().update("insert into ana_tran_code_service_mapping "
                + "(mapping_id, \"528_service_code\", tran_code) values (2, 'SVC-MAPPED', 'MAP2')");
        jdbc.getJdbcTemplate().update("insert into ana_tran_code_service_mapping "
                + "(mapping_id, \"528_service_code\", tran_code) values (3, '', 'IGNORED')");
        jdbc.getJdbcTemplate().update("insert into ana_tran_code_service_mapping "
                + "(mapping_id, \"528_service_code\", tran_code) values (4, 'SVC-EMPTY', '')");
        jdbc.getJdbcTemplate().update("insert into ana_tran_code_service_mapping "
                + "(mapping_id, \"528_service_code\", tran_code) values (5, '  SVC-TRIM  ', '  MAP3  ')");
        jdbc.getJdbcTemplate().update("insert into ana_tran_code_service_mapping "
                + "(mapping_id, \"528_service_code\", tran_code) values (6, '   ', 'IGNORED')");
        jdbc.getJdbcTemplate().update("insert into ana_tran_code_service_mapping "
                + "(mapping_id, \"528_service_code\", tran_code) values (7, 'SVC-TAB', chr(9))");
        jdbc.getJdbcTemplate().update("insert into ana_tran_catalog "
                + "(catalog_id, service_code, tran_code) values (1, 'SVC-MAPPED', 'CAT1')");
        jdbc.getJdbcTemplate().update("insert into ana_tran_catalog "
                + "(catalog_id, service_code, tran_code) values (2, 'SVC-CATALOG', 'CAT2')");
        jdbc.getJdbcTemplate().update("insert into ana_tran_catalog "
                + "(catalog_id, service_code, tran_code) values (3, '  SVC-CATALOG-TRIM  ', '  CAT3  ')");
        jdbc.getJdbcTemplate().update("insert into ana_tran_catalog "
                + "(catalog_id, service_code, tran_code) values (4, 'SVC-CATALOG-BLANK', '  ')");

        ParseTaskRunner runner = new ParseTaskRunner(mock(ParseTaskService.class),
                mock(ParseBucketProcessor.class), jdbc, mock(ThreadPoolTaskExecutor.class));

        assertThat(runner.loadCatalog()).containsExactlyInAnyOrderEntriesOf(Map.of(
                "SVC-MAPPED", "MAP1",
                "SVC-CATALOG", "CAT2",
                "SVC-TRIM", "MAP3",
                "SVC-CATALOG-TRIM", "CAT3"));
    }

    @Test
    void runLoadsTransactionCodeCacheOnceAndSharesItAcrossBuckets() {
        jdbc.getJdbcTemplate().update("insert into ana_tran_code_service_mapping "
                + "(mapping_id, \"528_service_code\", tran_code) values (1, 'SVC-MAPPED', 'MAP1')");
        jdbc.getJdbcTemplate().update("insert into ana_tran_catalog "
                + "(catalog_id, service_code, tran_code) values (1, 'SVC-CATALOG', 'CAT2')");
        NamedParameterJdbcTemplate jdbcSpy = spy(jdbc);
        ParseTaskService taskService = mock(ParseTaskService.class);
        ParseBucketProcessor bucketProcessor = mock(ParseBucketProcessor.class);
        ThreadPoolTaskExecutor executor = mock(ThreadPoolTaskExecutor.class);
        ParseTaskRow task = new ParseTaskRow(42L, java.time.LocalDate.of(2026, 11, 24), 2,
                "CREATED", 2, 0, 0, 0, 0);
        List<Map<String, String>> catalogs = new ArrayList<>();
        when(taskService.task(42L)).thenReturn(task);
        when(taskService.markRunning(42L)).thenReturn(true);
        when(taskService.runnableBuckets(42L)).thenReturn(List.of(1, 2));
        when(taskService.tryStartBucket(42L, 1)).thenReturn(true);
        when(taskService.tryStartBucket(42L, 2)).thenReturn(true);
        when(taskService.hasFailedBuckets(42L)).thenReturn(false);
        when(bucketProcessor.process(any(Long.class), any(java.time.LocalDate.class), any(Integer.class), any(Map.class)))
                .thenAnswer(invocation -> {
                    catalogs.add(invocation.getArgument(3));
                    return new ParseBucketResult(0, 0, 0);
                });
        doAnswer(invocation -> {
            ((Runnable) invocation.getArgument(0)).run();
            return null;
        }).when(executor).execute(any(Runnable.class));

        ParseTaskRunner runner = new ParseTaskRunner(taskService, bucketProcessor, jdbcSpy, executor);

        runner.run(42L);

        assertThat(catalogs).hasSize(2);
        assertThat(catalogs.get(0)).isSameAs(catalogs.get(1));
        verify(jdbcSpy, times(2)).query(anyString(), any(RowCallbackHandler.class));
    }
}
