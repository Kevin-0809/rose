package com.spdb.web;

import com.spdb.collect.CbsCollectForm;
import com.spdb.collect.CbsCollectResult;
import com.spdb.collect.CbsMessageCollectService;
import org.junit.jupiter.api.Test;
import org.springframework.ui.ConcurrentModel;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class CbsCollectControllerTest {

    @Test
    void pageAddsEmptyFormToModel() {
        CbsMessageCollectService service = mock(CbsMessageCollectService.class);
        CbsCollectController controller = new CbsCollectController(service);
        ConcurrentModel model = new ConcurrentModel();

        String view = controller.page(model);

        assertThat(view).isEqualTo("messages/collect-528");
        assertThat(model.getAttribute("active")).isEqualTo("message-collect-528");
        assertThat(model.getAttribute("form")).isEqualTo(CbsCollectForm.empty());
    }

    @Test
    void invalidPostReturnsFormWithError() {
        CbsMessageCollectService service = mock(CbsMessageCollectService.class);
        CbsCollectController controller = new CbsCollectController(service);
        CbsCollectForm form = new CbsCollectForm("", null, "21", "ALL");
        ConcurrentModel model = new ConcurrentModel();

        String view = controller.collect(form, model);

        assertThat(view).isEqualTo("messages/collect-528");
        assertThat(model.getAttribute("error")).asString().contains("来源IP");
        verifyNoInteractions(service);
    }

    @Test
    void validPostAddsCollectResultToModel() {
        CbsMessageCollectService service = mock(CbsMessageCollectService.class);
        CbsCollectController controller = new CbsCollectController(service);
        CbsCollectForm form = new CbsCollectForm("10.0.0.1", null, "2101", "SUCCESS");
        CbsCollectResult result = new CbsCollectResult(2, 1, 1, List.of(), List.of("jioyno=3 跳过"));
        when(service.collect(form)).thenReturn(result);
        ConcurrentModel model = new ConcurrentModel();

        String view = controller.collect(form, model);

        assertThat(view).isEqualTo("messages/collect-528");
        assertThat(model.getAttribute("result")).isEqualTo(result);
        assertThat(model.getAttribute("error")).isNull();
        verify(service).collect(form);
    }

    @Test
    void collectionFailureReturnsPageWithRootCauseMessage() {
        CbsMessageCollectService service = mock(CbsMessageCollectService.class);
        CbsCollectController controller = new CbsCollectController(service);
        CbsCollectForm form = new CbsCollectForm("10.0.0.1", null, "2101", "SUCCESS");
        when(service.collect(form)).thenThrow(new IllegalStateException("wrapper", new RuntimeException("连接失败")));
        ConcurrentModel model = new ConcurrentModel();

        String view = controller.collect(form, model);

        assertThat(view).isEqualTo("messages/collect-528");
        assertThat(model.getAttribute("error")).isEqualTo("采集失败：连接失败");
    }
}
