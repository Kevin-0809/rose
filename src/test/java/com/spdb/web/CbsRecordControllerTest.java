package com.spdb.web;

import com.spdb.cbs.CbsRecordDetail;
import com.spdb.cbs.CbsRecordRow;
import com.spdb.cbs.CbsRecordSearch;
import com.spdb.cbs.CbsRecordService;
import com.spdb.web.PageRequestParams;
import com.spdb.web.PagedResult;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.ui.ConcurrentModel;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class CbsRecordControllerTest {

    @Test
    void listAddsSearchAndResultToModel() {
        CbsRecordService service = mock(CbsRecordService.class);
        CbsRecordController controller = new CbsRecordController(service);
        PagedResult<CbsRecordRow> result = PagedResult.of(List.of(row()), 1,
                new PageRequestParams(1, 20));
        when(service.search(any(CbsRecordSearch.class), eq(new PageRequestParams(1, 20))))
                .thenReturn(result);
        ConcurrentModel model = new ConcurrentModel();

        String view = controller.list("1", "20261201", "20261202", "2101", "ALL",
                "T001", null, null, 1, 20, model);

        assertThat(view).isEqualTo("messages/cbs-records");
        assertThat(model.getAttribute("active")).isEqualTo("cbs-records");
        assertThat(model.getAttribute("search")).isInstanceOf(CbsRecordSearch.class);
        assertThat(model.getAttribute("result")).isEqualTo(result);
        verify(service).search(any(CbsRecordSearch.class), eq(new PageRequestParams(1, 20)));
    }

    @Test
    void invalidSearchReturnsEmptyResultWithoutQuerying() {
        CbsRecordService service = mock(CbsRecordService.class);
        CbsRecordController controller = new CbsRecordController(service);
        ConcurrentModel model = new ConcurrentModel();

        String view = controller.list(null, "2026", null, null, "ALL",
                null, null, null, 1, 20, model);

        assertThat(view).isEqualTo("messages/cbs-records");
        assertThat(model.getAttribute("error")).asString().contains("交易日期");
        PagedResult<?> result = (PagedResult<?>) model.getAttribute("result");
        assertThat(result).isNotNull();
        assertThat(result.total()).isZero();
        verifyNoInteractions(service);
    }

    @Test
    void detailAddsRecordToModel() {
        CbsRecordService service = mock(CbsRecordService.class);
        CbsRecordController controller = new CbsRecordController(service);
        CbsRecordDetail detail = detail();
        when(service.detail(1L)).thenReturn(Optional.of(detail));
        ConcurrentModel model = new ConcurrentModel();

        String view = controller.detail(1L, model);

        assertThat(view).isEqualTo("messages/cbs-record-detail");
        assertThat(model.getAttribute("active")).isEqualTo("cbs-records");
        assertThat(model.getAttribute("detail")).isEqualTo(detail);
    }

    @Test
    void detailShowsErrorWhenRecordMissing() {
        CbsRecordService service = mock(CbsRecordService.class);
        CbsRecordController controller = new CbsRecordController(service);
        when(service.detail(9L)).thenReturn(Optional.empty());
        ConcurrentModel model = new ConcurrentModel();

        controller.detail(9L, model);

        assertThat(model.getAttribute("error")).asString().contains("9");
    }

    @Test
    void messageReturnsBinaryDownload() {
        CbsRecordService service = mock(CbsRecordService.class);
        CbsRecordController controller = new CbsRecordController(service);
        when(service.message(1L)).thenReturn(Optional.of(new byte[]{1, 2, 3}));

        ResponseEntity<byte[]> response = controller.message(1L);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).containsExactly(1, 2, 3);
        assertThat(response.getHeaders().getContentDisposition().getFilename())
                .isEqualTo("bjybw-1.bin");
    }

    @Test
    void messageReturnsNotFoundWhenRecordMissing() {
        CbsRecordService service = mock(CbsRecordService.class);
        CbsRecordController controller = new CbsRecordController(service);
        when(service.message(9L)).thenReturn(Optional.empty());

        ResponseEntity<byte[]> response = controller.message(9L);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    }

    private CbsRecordRow row() {
        return new CbsRecordRow(1L, "20261201", 93000, "2101", "T001", "G1", "J1",
                "AAAAAAA", "0", "0", new BigDecimal("1.234"), new BigDecimal("2.345"));
    }

    private CbsRecordDetail detail() {
        return new CbsRecordDetail(1L, "20261201", 93000, "2101", "T001", "G1", "J1",
                "0", new BigDecimal("1.234"), new BigDecimal("2.345"), "0001", "T0001",
                "AAAAAAA", "0", "S030030014FcyCollCrspBnkLkgQry&sop", 64,
                "00002501010003", null, "00010203");
    }
}
