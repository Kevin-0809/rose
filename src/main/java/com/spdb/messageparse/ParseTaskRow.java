package com.spdb.messageparse;

import java.time.LocalDate;

public record ParseTaskRow(long taskId, LocalDate processDate, int parallelism, String status,
                           int totalBucketCount, int completedBucketCount, long processedCount,
                           long successCount, long errorCount) {
}
