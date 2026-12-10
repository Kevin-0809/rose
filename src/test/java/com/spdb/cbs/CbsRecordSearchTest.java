package com.spdb.cbs;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class CbsRecordSearchTest {

    @Test
    void defaultsToAllResponsesAndParsesTranCodes() {
        CbsRecordSearch search = new CbsRecordSearch(" 1 ", " 20261201 ", "20261202",
                "2101, 2102，2101\n2103", null, "T001", "G001", "J001");

        assertThat(search.cleanJioyno()).isEqualTo("1");
        assertThat(search.cleanResponseCategory()).isEqualTo(CbsRecordSearch.RESPONSE_ALL);
        assertThat(search.tranCodeList()).containsExactly("2101", "2102", "2103");
        assertThat(search.validationError()).isNull();
    }

    @Test
    void parsesAlphanumericTranCodesAndUppercasesLetters() {
        CbsRecordSearch search = new CbsRecordSearch(null, null, null,
                "a0b1, Z999，a0b1", "ALL", null, null, null);

        assertThat(search.tranCodeList()).containsExactly("A0B1", "Z999");
        assertThat(search.validationError()).isNull();
    }

    @Test
    void rejectsInvalidJioyno() {
        CbsRecordSearch search = new CbsRecordSearch("ABC", null, null, null, null, null, null, null);

        assertThat(search.validationError()).contains("流水序号");
    }

    @Test
    void rejectsInvalidDateAndReversedRange() {
        assertThat(new CbsRecordSearch(null, "2026121", null, null, null, null, null, null)
                .validationError()).contains("起始格式");
        assertThat(new CbsRecordSearch(null, "20260230", null, null, null, null, null, null)
                .validationError()).contains("起始格式");
        assertThat(new CbsRecordSearch(null, "20261203", "20261201", null, null, null, null, null)
                .validationError()).contains("起始不能大于结束");
    }

    @Test
    void rejectsInvalidTranCodeAndCategory() {
        assertThat(new CbsRecordSearch(null, null, null, "210", null, null, null, null)
                .validationError()).contains("四位字母或数字");
        assertThat(new CbsRecordSearch(null, null, null, null, "UNKNOWN", null, null, null)
                .validationError()).contains("响应码类别");
    }

    @Test
    void rejectsOverlongTellerAndSerials() {
        assertThat(new CbsRecordSearch(null, null, null, null, null, "123456789", null, null)
                .validationError()).contains("柜员号");
        assertThat(new CbsRecordSearch(null, null, null, null, null, null, "1234567890123", null)
                .validationError()).contains("柜员流水");
        assertThat(new CbsRecordSearch(null, null, null, null, null, null, null, "1234567890123")
                .validationError()).contains("交易流水");
    }
}
