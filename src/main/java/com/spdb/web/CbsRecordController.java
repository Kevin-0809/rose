package com.spdb.web;

import com.spdb.cbs.CbsRecordDetail;
import com.spdb.cbs.CbsRecordSearch;
import com.spdb.cbs.CbsRecordService;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;

import java.util.List;
import java.util.Optional;

@Controller
public class CbsRecordController {
    private static final String LIST_VIEW = "messages/cbs-records";
    private static final String DETAIL_VIEW = "messages/cbs-record-detail";
    private static final String ACTIVE = "cbs-records";

    private final CbsRecordService cbsRecordService;

    public CbsRecordController(CbsRecordService cbsRecordService) {
        this.cbsRecordService = cbsRecordService;
    }

    @GetMapping("/messages/cbs-records")
    public String list(@RequestParam(required = false) String jioyno,
                       @RequestParam(required = false) String dateFrom,
                       @RequestParam(required = false) String dateTo,
                       @RequestParam(required = false) String tranCodes,
                       @RequestParam(required = false) String responseCategory,
                       @RequestParam(required = false) String tellerNo,
                       @RequestParam(required = false) String guiyls,
                       @RequestParam(required = false) String jioyls,
                       @RequestParam(required = false) Integer page,
                       @RequestParam(required = false) Integer size,
                       Model model) {
        CbsRecordSearch search = new CbsRecordSearch(jioyno, dateFrom, dateTo, tranCodes,
                responseCategory, tellerNo, guiyls, jioyls);
        PageRequestParams pageParams = PageRequestParams.of(page, size);
        model.addAttribute("active", ACTIVE);
        model.addAttribute("search", search);
        String validationError = search.validationError();
        if (validationError != null) {
            model.addAttribute("error", validationError);
            model.addAttribute("result", PagedResult.of(List.of(), 0, pageParams));
            return LIST_VIEW;
        }
        model.addAttribute("result", cbsRecordService.search(search, pageParams));
        return LIST_VIEW;
    }

    @GetMapping("/messages/cbs-records/{jioyno}")
    public String detail(@PathVariable long jioyno, Model model) {
        model.addAttribute("active", ACTIVE);
        model.addAttribute("jioyno", jioyno);
        Optional<CbsRecordDetail> detail = cbsRecordService.detail(jioyno);
        if (detail.isEmpty()) {
            model.addAttribute("error", "未找到流水序号 " + jioyno + " 的记录");
        } else {
            model.addAttribute("detail", detail.get());
        }
        return DETAIL_VIEW;
    }

    @GetMapping("/messages/cbs-records/{jioyno}/message")
    public ResponseEntity<byte[]> message(@PathVariable long jioyno) {
        return cbsRecordService.message(jioyno)
                .map(message -> ResponseEntity.ok()
                        .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                                .filename("bjybw-" + jioyno + ".bin")
                                .build()
                                .toString())
                        .contentType(MediaType.APPLICATION_OCTET_STREAM)
                        .body(message))
                .orElseGet(() -> ResponseEntity.notFound().build());
    }
}
