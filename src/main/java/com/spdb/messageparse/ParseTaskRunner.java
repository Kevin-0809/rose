package com.spdb.messageparse;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

@Component
public class ParseTaskRunner {
    private final ParseTaskService taskService;
    private final ParseBucketProcessor bucketProcessor;
    private final NamedParameterJdbcTemplate targetJdbc;
    private final ThreadPoolTaskExecutor bucketExecutor;

    public ParseTaskRunner(ParseTaskService taskService,
                           ParseBucketProcessor bucketProcessor,
                           NamedParameterJdbcTemplate targetJdbc,
                           @Qualifier("messageParseBucketExecutor") ThreadPoolTaskExecutor bucketExecutor) {
        this.taskService = taskService;
        this.bucketProcessor = bucketProcessor;
        this.targetJdbc = targetJdbc;
        this.bucketExecutor = bucketExecutor;
    }

    public void run(long taskId) {
        ParseTaskRow task = taskService.task(taskId);
        if (task == null || !taskService.markRunning(taskId)) {
            return;
        }
        try {
            Map<String, String> catalog = loadCatalog();
            List<Integer> bucketNos = taskService.runnableBuckets(taskId);
            List<CompletableFuture<Void>> inFlight = new ArrayList<>();
            for (Integer bucketNo : bucketNos) {
                joinAtCapacity(inFlight, task.parallelism());
                inFlight.add(CompletableFuture.runAsync(() -> runBucket(task, bucketNo, catalog), bucketExecutor));
            }
            joinAll(inFlight);
            taskService.refreshCounters(taskId);
            taskService.finish(taskId, taskService.hasFailedBuckets(taskId) ? "FAILED" : "COMPLETED",
                    taskService.hasFailedBuckets(taskId) ? "存在处理失败的分桶，请续跑" : null);
        } catch (Exception e) {
            taskService.refreshCounters(taskId);
            taskService.finish(taskId, "FAILED", e.getMessage());
        }
    }

    private void runBucket(ParseTaskRow task, int bucketNo, Map<String, String> catalog) {
        if (!taskService.tryStartBucket(task.taskId(), bucketNo)) {
            return;
        }
        try {
            ParseBucketResult result = bucketProcessor.process(task.taskId(), task.processDate(), bucketNo, catalog,
                    task.sourceTable());
            taskService.completeBucket(task.taskId(), bucketNo, result);
        } catch (Exception e) {
            taskService.failBucket(task.taskId(), bucketNo, e.getMessage());
        } finally {
            taskService.refreshCounters(task.taskId());
        }
    }

    Map<String, String> loadCatalog() {
        Map<String, String> result = new LinkedHashMap<>();
        targetJdbc.query("select \"528_service_code\", tran_code "
                        + "from ana_tran_code_service_mapping order by mapping_id", rs -> {
                    String serviceCode = rs.getString("528_service_code");
                    String tranCode = rs.getString("tran_code");
                    if (serviceCode != null && !serviceCode.isBlank()
                            && tranCode != null && !tranCode.isBlank()) {
                        result.putIfAbsent(serviceCode.trim(), tranCode.trim());
                    }
                });
        targetJdbc.query("select service_code, tran_code from ana_tran_catalog order by catalog_id", rs -> {
            String serviceCode = rs.getString("service_code");
            String tranCode = rs.getString("tran_code");
            if (serviceCode != null && !serviceCode.isBlank()
                    && tranCode != null && !tranCode.isBlank()) {
                result.putIfAbsent(serviceCode.trim(), tranCode.trim());
            }
        });
        Set<String> replayCodes = new HashSet<>();
        targetJdbc.query("select tran_code from ana_replay_transaction_catalog", rs -> {
            String code = rs.getString("tran_code");
            if (code != null && !code.isBlank()) {
                String normalized = code.trim();
                replayCodes.add(normalized.substring(0, Math.min(4, normalized.length())));
            }
        });
        result.entrySet().removeIf(entry -> {
            String code = entry.getValue();
            return !replayCodes.contains(code.substring(0, Math.min(4, code.length())));
        });
        return result;
    }

    private void joinAtCapacity(List<CompletableFuture<Void>> futures, int parallelism) {
        while (futures.size() >= parallelism) {
            CompletableFuture.anyOf(futures.toArray(CompletableFuture[]::new)).join();
            futures.removeIf(CompletableFuture::isDone);
        }
    }

    private void joinAll(List<CompletableFuture<Void>> futures) {
        while (!futures.isEmpty()) {
            CompletableFuture.anyOf(futures.toArray(CompletableFuture[]::new)).join();
            futures.removeIf(CompletableFuture::isDone);
        }
    }
}
