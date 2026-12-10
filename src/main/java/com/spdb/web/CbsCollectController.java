package com.spdb.web;

import com.spdb.collect.CbsCollectForm;
import com.spdb.collect.CbsMessageCollectService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PostMapping;

@Controller
public class CbsCollectController {
    private static final Logger log = LoggerFactory.getLogger(CbsCollectController.class);
    private static final String VIEW = "messages/collect-528";
    private static final String ACTIVE = "message-collect-528";

    private final CbsMessageCollectService cbsMessageCollectService;

    public CbsCollectController(CbsMessageCollectService cbsMessageCollectService) {
        this.cbsMessageCollectService = cbsMessageCollectService;
    }

    @GetMapping("/messages/collect-528")
    public String page(Model model) {
        model.addAttribute("active", ACTIVE);
        model.addAttribute("form", CbsCollectForm.empty());
        return VIEW;
    }

    @PostMapping("/messages/collect-528")
    public String collect(@ModelAttribute("form") CbsCollectForm form, Model model) {
        model.addAttribute("active", ACTIVE);
        model.addAttribute("form", form);
        String validationError = form.validationError();
        if (validationError != null) {
            model.addAttribute("error", validationError);
            return VIEW;
        }
        try {
            model.addAttribute("result", cbsMessageCollectService.collect(form));
        } catch (RuntimeException ex) {
            log.warn("528 message collection failed", ex);
            model.addAttribute("error", "采集失败：" + rootMessage(ex));
        }
        return VIEW;
    }

    private String rootMessage(RuntimeException ex) {
        Throwable cause = ex;
        while (cause.getCause() != null) {
            cause = cause.getCause();
        }
        return cause.getMessage() == null ? cause.getClass().getSimpleName() : cause.getMessage();
    }
}
