package com.spdb.messageparse;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.PreparedStatementCreator;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;

import javax.sql.DataSource;
import java.sql.ResultSet;
import java.time.LocalDate;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class ParseBucketProcessorTest {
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
