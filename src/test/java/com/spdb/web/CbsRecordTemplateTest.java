package com.spdb.web;

import com.spdb.cbs.CbsRecordDetail;
import com.spdb.cbs.CbsRecordRow;
import com.spdb.cbs.CbsRecordSearch;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockServletContext;
import org.thymeleaf.context.WebContext;
import org.thymeleaf.spring6.SpringTemplateEngine;
import org.thymeleaf.templatemode.TemplateMode;
import org.thymeleaf.templateresolver.ClassLoaderTemplateResolver;
import org.thymeleaf.web.servlet.JakartaServletWebApplication;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class CbsRecordTemplateTest {

    @Test
    void listTemplateContainsFiltersTableAndPager() throws Exception {
        String html = read("/templates/messages/cbs-records.html");

        assertThat(html).contains("action=\"/messages/cbs-records\"")
                .contains("name=\"jioyno\"")
                .contains("name=\"dateFrom\"")
                .contains("name=\"dateTo\"")
                .contains("name=\"tranCodes\"")
                .contains("name=\"responseCategory\"")
                .contains("value=\"ALL\"")
                .contains("value=\"SUCCESS\"")
                .contains("value=\"FAILED\"")
                .contains("name=\"tellerNo\"")
                .contains("name=\"guiyls\"")
                .contains("name=\"jioyls\"")
                .contains("fragments/layout :: pager")
                .contains("/messages/cbs-records/{id}");
    }

    @Test
    void detailTemplateContainsFieldsHexAndDownload() throws Exception {
        String html = read("/templates/messages/cbs-record-detail.html");

        assertThat(html).contains("${detail.jioyno()}")
                .contains("${detail.yycwdm()}")
                .contains("detail.globalSeqNo()")
                .contains("${detail.txnCodePreview()}")
                .contains("detail.hexMessage()")
                .contains("/messages/cbs-records/{id}/message")
                .contains("报文 Hex")
                .contains("下载原始报文");
    }

    @Test
    void listTemplateRendersQueryResult() {
        Map<String, Object> variables = new HashMap<>();
        variables.put("active", "cbs-records");
        variables.put("search", new CbsRecordSearch("1", "20261201", "20261202",
                "2101", "ALL", "T001", "G1", "J1"));
        variables.put("result", PagedResult.of(List.of(new CbsRecordRow(1L,
                "20261201", 93000, "2101", "T001", "G1", "J1", "AAAAAAA", "0", "0",
                new BigDecimal("1.234"), new BigDecimal("2.345"))), 1,
                new PageRequestParams(1, 20)));

        String html = render("messages/cbs-records", variables);

        assertThat(html).contains("20261201")
                .contains("2101")
                .contains("AAAAAAA")
                .contains("详情")
                .contains("共 1 条");
    }

    @Test
    void detailTemplateRendersHexMessage() {
        Map<String, Object> variables = new HashMap<>();
        variables.put("active", "cbs-records");
        variables.put("detail", new CbsRecordDetail(1L, "20261201", 93000,
                "2101", "T001", "G1", "J1", "0", new BigDecimal("1.234"),
                new BigDecimal("2.345"), "0001", "T0001", "AAAAAAA", "0",
                "S030030014FcyCollCrspBnkLkgQry&sop", 4, "00002501010003", null,
                "00010203"));

        String html = render("messages/cbs-record-detail", variables);

        assertThat(html).contains("00010203")
                .contains("S030030014FcyCollCrspBnkLkgQry&amp;sop")
                .contains("4 字节")
                .contains("下载原始报文");
    }

    private String render(String template, Map<String, Object> variables) {
        SpringTemplateEngine engine = new SpringTemplateEngine();
        engine.setTemplateResolver(resolver());
        MockServletContext servletContext = new MockServletContext();
        MockHttpServletRequest request = new MockHttpServletRequest(servletContext);
        MockHttpServletResponse response = new MockHttpServletResponse();
        WebContext context = new WebContext(
                JakartaServletWebApplication.buildApplication(servletContext)
                        .buildExchange(request, response),
                Locale.SIMPLIFIED_CHINESE,
                variables);
        return engine.process(template, context);
    }

    private ClassLoaderTemplateResolver resolver() {
        ClassLoaderTemplateResolver resolver = new ClassLoaderTemplateResolver();
        resolver.setPrefix("templates/");
        resolver.setSuffix(".html");
        resolver.setTemplateMode(TemplateMode.HTML);
        resolver.setCharacterEncoding(StandardCharsets.UTF_8.name());
        return resolver;
    }

    private String read(String path) throws Exception {
        return new String(getClass().getResourceAsStream(path).readAllBytes(), StandardCharsets.UTF_8);
    }
}
