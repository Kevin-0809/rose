package com.spdb.messageparse;

public record ParseBucketResult(long processedCount, long successCount, long errorCount) {
}
