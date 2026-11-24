package com.spdb.messageparse;

import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class ParseTaskRunnerTest {

    @Test
    void loadCatalogPrioritizesMappingsAndAddsCatalogOnlyServices() {
        JdbcDataSource dataSource = new JdbcDataSource();
        dataSource.setURL("jdbc:h2:mem:parse-task-runner;DB_CLOSE_DELAY=-1");
        NamedParameterJdbcTemplate jdbc = new NamedParameterJdbcTemplate(dataSource);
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
        jdbc.getJdbcTemplate().update("insert into ana_tran_code_service_mapping "
                + "(mapping_id, \"528_service_code\", tran_code) values (1, 'SVC-MAPPED', 'MAP1')");
        jdbc.getJdbcTemplate().update("insert into ana_tran_code_service_mapping "
                + "(mapping_id, \"528_service_code\", tran_code) values (2, 'SVC-MAPPED', 'MAP2')");
        jdbc.getJdbcTemplate().update("insert into ana_tran_code_service_mapping "
                + "(mapping_id, \"528_service_code\", tran_code) values (3, '', 'IGNORED')");
        jdbc.getJdbcTemplate().update("insert into ana_tran_code_service_mapping "
                + "(mapping_id, \"528_service_code\", tran_code) values (4, 'SVC-EMPTY', '')");
        jdbc.getJdbcTemplate().update("insert into ana_tran_catalog "
                + "(catalog_id, service_code, tran_code) values (1, 'SVC-MAPPED', 'CAT1')");
        jdbc.getJdbcTemplate().update("insert into ana_tran_catalog "
                + "(catalog_id, service_code, tran_code) values (2, 'SVC-CATALOG', 'CAT2')");

        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        ParseTaskRunner runner = new ParseTaskRunner(mock(ParseTaskService.class),
                mock(ParseBucketProcessor.class), jdbc, executor);

        assertThat(runner.loadCatalog()).containsExactlyInAnyOrderEntriesOf(Map.of(
                "SVC-MAPPED", "MAP1",
                "SVC-CATALOG", "CAT2"));
    }
}
