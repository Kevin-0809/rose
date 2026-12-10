package com.spdb.collect;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class CbsCollectFormTest {

    @Test
    void parsesTranCodesWithMixedSeparatorsAndKeepsFirstOccurrence() {
        CbsCollectForm form = new CbsCollectForm("10.0.0.1", null, "2101, 2102，2101\n2103", "SUCCESS");

        assertThat(form.tranCodeList()).containsExactly("2101", "2102", "2103");
    }

    @Test
    void defaultsToSuccessCategory() {
        CbsCollectForm form = new CbsCollectForm("10.0.0.1", null, "2101", null);

        assertThat(form.successOnly()).isTrue();
        assertThat(form.validationError()).isNull();
    }

    @Test
    void parsesAlphanumericTranCodesAndUppercasesLetters() {
        CbsCollectForm form = new CbsCollectForm("10.0.0.1", null, "a0b1, Z999，a0b1", "ALL");

        assertThat(form.tranCodeList()).containsExactly("A0B1", "Z999");
        assertThat(form.validationError()).isNull();
    }

    @Test
    void allowsJioynoOnlyWithoutTranCodes() {
        CbsCollectForm form = new CbsCollectForm("10.0.0.1", "123456", "", "ALL");

        assertThat(form.cleanJioyno()).isEqualTo("123456");
        assertThat(form.jioynoValue()).isEqualTo(123456L);
        assertThat(form.tranCodeList()).isEmpty();
        assertThat(form.validationError()).isNull();
    }

    @Test
    void combinesJioynoWithTranCodes() {
        CbsCollectForm form = new CbsCollectForm("10.0.0.1", "123456", "2101,2102", "ALL");

        assertThat(form.jioynoValue()).isEqualTo(123456L);
        assertThat(form.tranCodeList()).containsExactly("2101", "2102");
        assertThat(form.validationError()).isNull();
    }

    @Test
    void rejectsMissingJioynoAndTranCodes() {
        CbsCollectForm form = new CbsCollectForm("10.0.0.1", " ", "", "ALL");

        assertThat(form.validationError()).contains("流水序号或四位交易码");
    }

    @Test
    void rejectsInvalidJioyno() {
        CbsCollectForm form = new CbsCollectForm("10.0.0.1", "12AB", "", "ALL");

        assertThat(form.validationError()).contains("流水序号");
    }

    @Test
    void rejectsNonFourDigitTranCode() {
        CbsCollectForm form = new CbsCollectForm("10.0.0.1", null, "21", "ALL");

        assertThat(form.validationError()).contains("四位字母或数字");
    }

    @Test
    void rejectsTranCodeWithSymbols() {
        CbsCollectForm form = new CbsCollectForm("10.0.0.1", null, "A0-1", "ALL");

        assertThat(form.validationError()).contains("四位字母或数字");
    }

    @Test
    void rejectsBlankSourceIp() {
        CbsCollectForm form = new CbsCollectForm(" ", null, "2101", "ALL");

        assertThat(form.validationError()).contains("来源IP");
    }

    @Test
    void rejectsUnknownCategory() {
        CbsCollectForm form = new CbsCollectForm("10.0.0.1", null, "2101", "FAILED");

        assertThat(form.validationError()).contains("响应码类别");
    }
}
