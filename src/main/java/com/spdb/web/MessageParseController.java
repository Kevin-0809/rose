package com.spdb.web;

import com.spdb.messageparse.ParseTaskRow;
import com.spdb.messageparse.ParseTaskService;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;

import java.time.LocalDate;
import java.util.Map;

@Controller
public class MessageParseController {
    private final ParseTaskService taskService;

    public MessageParseController(ParseTaskService taskService) {
        this.taskService = taskService;
    }

    @GetMapping("/messages/request-parse")
    public String page(Model model) {
        model.addAttribute("active", "message-request-parse");
        model.addAttribute("defaultDate", LocalDate.now());
        model.addAttribute("sourceTable", "msg_flow_log_request partition(p"
                + LocalDate.now().toString().replace("-", "") + ")");
        return "messages/request-parse";
    }

    @PostMapping("/messages/request-parse/start")
    public String start(@RequestParam(required = false) String processDate,
                        @RequestParam(defaultValue = "16") int parallelism,
                        @RequestParam(required = false) String sourceTable,
                        Model model) {
        try {
            long taskId = taskService.create(processDate == null || processDate.isBlank()
                    ? LocalDate.now() : LocalDate.parse(processDate), parallelism, sourceTable);
            return "redirect:/messages/request-parse/" + taskId;
        } catch (IllegalArgumentException e) {
            model.addAttribute("active", "message-request-parse");
            model.addAttribute("defaultDate", processDate);
            model.addAttribute("sourceTable", sourceTable);
            model.addAttribute("error", e.getMessage());
            return "messages/request-parse";
        }
    }

    @GetMapping("/messages/request-parse/{id}")
    public String progressPage(@PathVariable long id, Model model) {
        model.addAttribute("active", "message-request-parse");
        model.addAttribute("task", taskService.task(id));
        return "messages/request-parse-progress";
    }

    @GetMapping("/messages/request-parse/{id}/status")
    @ResponseBody
    public ParseTaskRow status(@PathVariable long id) {
        return taskService.task(id);
    }

    @PostMapping("/messages/request-parse/{id}/resume")
    public String resume(@PathVariable long id) {
        taskService.resume(id);
        return "redirect:/messages/request-parse/" + id;
    }
}
