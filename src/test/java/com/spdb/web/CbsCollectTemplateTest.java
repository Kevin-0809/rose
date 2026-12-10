package com.spdb.web;

import com.spdb.collect.CbsCollectForm;
import com.spdb.collect.CbsCollectResult;
import org.junit.jupiter.api.Test;
import org.thymeleaf.context.Context;
import org.thymeleaf.spring6.SpringTemplateEngine;
import org.thymeleaf.templatemode.TemplateMode;
import org.thymeleaf.templateresolver.ClassLoaderTemplateResolver;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class CbsCollectTemplateTest {

    @Test
    void templateContainsCollectFormAndResultSummary() throws Exception {
        String html = new String(
                getClass().getResourceAsStream("/templates/messages/collect-528.html").readAllBytes(),
                StandardCharsets.UTF_8
        );

        assertThat(html).contains("action=\"/messages/collect-528\"")
                .contains("name=\"sourceIp\"")
                .contains("name=\"jioyno\"")
                .contains("name=\"tranCodes\"")
                .contains("<select name=\"responseCategory\">")
                .contains("value=\"SUCCESS\"")
                .contains("value=\"ALL\"")
                .contains("${result.scannedRows()}")
                .contains("${result.insertedRows()}")
                .contains("${result.skippedRows()}")
                .contains("#strings.listJoin(result.fallbackTranCodes(), ', ')")
                .contains("${result.errors()}")
                .contains("th:if=\"${error}\"");    }

    @Test
    void templateRendersFormValuesAndResultDetails() {
        ClassLoaderTemplateResolver resolver = new ClassLoaderTemplateResolver();
        resolver.setPrefix("templates/");
        resolver.setSuffix(".html");
        resolver.setTemplateMode(TemplateMode.HTML);
        resolver.setCharacterEncoding(StandardCharsets.UTF_8.name());
        SpringTemplateEngine engine = new SpringTemplateEngine();
        engine.setTemplateResolver(resolver);
        Context context = new Context();
        context.setVariable("active", "message-collect-528");
        context.setVariable("form", new CbsCollectForm("10.0.0.1", "123456", "2101,2102", "ALL"));
        context.setVariable("result", new CbsCollectResult(
                3, 2, 1, List.of("2102"), List.of("jioyno=3 跳过：系统头数据不足")));

        String html = engine.process("messages/collect-528", context);

        assertThat(html).contains("value=\"10.0.0.1\"")
                .contains("value=\"123456\"")
                .contains("2101,2102")
                .contains("2102")
                .contains("jioyno=3 跳过：系统头数据不足")
                .contains("已按四位码兜底");
    }
}
