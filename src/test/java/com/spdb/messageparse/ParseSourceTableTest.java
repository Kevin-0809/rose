package com.spdb.messageparse;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ParseSourceTableTest {
    @Test
    void usesSelectedTableWithoutPartition() {
        assertThat(ParseSourceTable.expression(" bxds.request_filtered ", LocalDate.of(2026, 11, 25)))
                .isEqualTo("bxds.request_filtered");
    }

    @Test
    void keepsDefaultDatePartition() {
        assertThat(ParseSourceTable.expression(" ", LocalDate.of(2026, 11, 25)))
                .isEqualTo("msg_flow_log_request partition (p20261125)");
    }

    @Test
    void rejectsSqlFragmentsBeforeTaskCreation() {
        for (String value : new String[]{"requests;drop table t", "requests where 1=1", "a.b.c", "\"requests\"", "requests--"}) {
            assertThatThrownBy(() -> ParseSourceTable.normalize(value)).isInstanceOf(IllegalArgumentException.class);
        }
    }
}
