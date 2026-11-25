package com.spdb.messageparse;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.PreparedStatementCreator;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.h2.jdbcx.JdbcDataSource;

import javax.sql.DataSource;
import java.sql.ResultSet;
import java.time.LocalDate;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class ParseBucketProcessorTest {
    @Test
    void queriesSelectedTableWithoutDefaultPartition() throws Exception {
        NamedParameterJdbcTemplate source = mock(NamedParameterJdbcTemplate.class);
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(source.getJdbcTemplate()).thenReturn(jdbc);
        java.sql.Connection connection = mock(java.sql.Connection.class);
        when(connection.prepareStatement(any(String.class), anyInt(), anyInt()))
                .thenReturn(mock(java.sql.PreparedStatement.class));
        doAnswer(invocation -> {
            invocation.<PreparedStatementCreator>getArgument(0).createPreparedStatement(connection);
            return null;
        }).when(jdbc).query(any(PreparedStatementCreator.class), any(RowCallbackHandler.class));
        ParseBucketProcessor processor = new ParseBucketProcessor(mock(DataSource.class), source,
                mock(NamedParameterJdbcTemplate.class), mock(PlatformTransactionManager.class), new RequestMessageParser());

        assertThat(processor.process(1L, LocalDate.of(2026, 11, 25), 0, Map.of(), "bxds.request_filtered"))
                .isEqualTo(new ParseBucketResult(0, 0, 0));
        verify(connection).prepareStatement(argThat(sql -> sql.contains("from bxds.request_filtered")
                        && !sql.contains("partition") && !sql.contains("msg_flow_log_request")),
                eq(ResultSet.TYPE_FORWARD_ONLY), eq(ResultSet.CONCUR_READ_ONLY));
    }

    @Test
    void writesRequestWithoutReadingResponseOrRegisteringReturnCode() throws Exception {
        NamedParameterJdbcTemplate source = mock(NamedParameterJdbcTemplate.class);
        JdbcTemplate sourceJdbc = mock(JdbcTemplate.class);
        when(source.getJdbcTemplate()).thenReturn(sourceJdbc);
        ResultSet row = mock(ResultSet.class);
        when(row.getString("source_ip")).thenReturn("127.0.0.1");
        when(row.getString("trans_id")).thenReturn("REQUEST-1");
        when(row.getString("txn_code")).thenReturn("SVC&soap");
        when(row.getString("message_type")).thenReturn("soap");
        when(row.getBytes("request_message")).thenReturn(
                "<ConsumerId>0202</ConsumerId><TranDate>20261126</TranDate>".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        doAnswer(invocation -> {
            invocation.<RowCallbackHandler>getArgument(1).processRow(row);
            return null;
        }).when(sourceJdbc).query(any(PreparedStatementCreator.class), any(RowCallbackHandler.class));

        JdbcDataSource dataSource = new JdbcDataSource();
        dataSource.setURL("jdbc:h2:mem:request_without_response_" + System.nanoTime() + ";DB_CLOSE_DELAY=-1");
        NamedParameterJdbcTemplate target = new NamedParameterJdbcTemplate(dataSource);
        try {
            target.getJdbcTemplate().execute("""
                    create table msg_flow_request_parse (
                        source_ip varchar(64), trans_id varchar(64), s_code varchar(64), txn_time bigint,
                        consumer_sys_id varchar(64), tran_seq_no varchar(64), tran_code varchar(64), tran_date varchar(32),
                        return_code varchar(64) default 'UNSET', updated_at timestamp)
                    """);
            ParseBucketProcessor processor = new ParseBucketProcessor(mock(DataSource.class), source, target,
                    new DataSourceTransactionManager(dataSource), new RequestMessageParser());

            assertThat(processor.process(1L, LocalDate.of(2026, 11, 24), 0, Map.of("SVC", "1234")))
                    .isEqualTo(new ParseBucketResult(1, 1, 0));
            assertThat(target.getJdbcTemplate().queryForObject(
                    "select return_code from msg_flow_request_parse", String.class)).isEqualTo("UNSET");
            assertThat(target.getJdbcTemplate().queryForObject(
                    "select tran_date from msg_flow_request_parse", String.class)).isEqualTo("20261126");
            verify(source).getJdbcTemplate();
            verifyNoMoreInteractions(source);
        } finally {
            target.getJdbcTemplate().execute("SHUTDOWN");
        }
    }

    @Test
    void skipsUnmappedServiceBeforeParsingAndDoesNotWriteErrors() throws Exception {
        NamedParameterJdbcTemplate source = mock(NamedParameterJdbcTemplate.class);
        NamedParameterJdbcTemplate target = mock(NamedParameterJdbcTemplate.class);
        JdbcTemplate sourceJdbc = mock(JdbcTemplate.class);
        JdbcTemplate targetJdbc = mock(JdbcTemplate.class);
        when(source.getJdbcTemplate()).thenReturn(sourceJdbc);
        when(target.getJdbcTemplate()).thenReturn(targetJdbc);
        ResultSet row = mock(ResultSet.class);
        when(row.getString("txn_code")).thenReturn("UNMAPPED&soap");
        when(row.getString("message_type")).thenReturn("soap");
        doAnswer(invocation -> {
            invocation.<RowCallbackHandler>getArgument(1).processRow(row);
            return null;
        }).when(sourceJdbc).query(any(PreparedStatementCreator.class), any(RowCallbackHandler.class));
        RequestMessageParser parser = mock(RequestMessageParser.class);
        ParseBucketProcessor processor = new ParseBucketProcessor(mock(DataSource.class), source, target,
                mock(PlatformTransactionManager.class), parser);

        ParseBucketResult result = processor.process(1L, LocalDate.of(2026, 11, 24), 0, Map.of());

        assertThat(result).isEqualTo(new ParseBucketResult(1, 0, 0));
        verifyNoInteractions(parser, targetJdbc);
    }
}
