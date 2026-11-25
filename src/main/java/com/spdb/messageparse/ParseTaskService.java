package com.spdb.messageparse;

import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.Date;
import java.time.LocalDate;
import java.util.List;
import java.util.ArrayList;

@Service
public class ParseTaskService {
    static final int BUCKET_COUNT = 6000;
    static final int MAX_PARALLELISM = 64;

    private final NamedParameterJdbcTemplate jdbc;
    private final TransactionTemplate transactionTemplate;
    private final ParseTaskLauncher launcher;

    public ParseTaskService(NamedParameterJdbcTemplate jdbc,
                            org.springframework.transaction.PlatformTransactionManager transactionManager,
                            ParseTaskLauncher launcher) {
        this.jdbc = jdbc;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
        this.launcher = launcher;
    }

    public long create(LocalDate date, int parallelism) {
        return create(date, parallelism, "msg_flow_log_request partition(p"
                + date.toString().replace("-", "") + ")");
    }

    public long create(LocalDate date, int parallelism, String sourceTable) {
        String normalizedTable = ParseSourceTable.normalize(sourceTable);
        if (date == null) {
            throw new IllegalArgumentException("请选择处理日期");
        }
        if (parallelism < 1 || parallelism > MAX_PARALLELISM) {
            throw new IllegalArgumentException("并发数必须在1到64之间");
        }
        Long taskId = transactionTemplate.execute(status -> {
            KeyHolder holder = new GeneratedKeyHolder();
            jdbc.update("""
                    insert into msg_flow_request_parse_task(process_date, parallelism, status, total_bucket_count, source_table)
                    values (:processDate, :parallelism, 'CREATED', :bucketCount, :sourceTable)
                    """, new MapSqlParameterSource()
                    .addValue("processDate", Date.valueOf(date))
                    .addValue("parallelism", parallelism)
                    .addValue("sourceTable", normalizedTable)
                    .addValue("bucketCount", BUCKET_COUNT), holder, new String[]{"task_id"});
            Number key = holder.getKey();
            if (key == null) {
                throw new IllegalStateException("解析任务创建失败");
            }
            long id = key.longValue();
            List<MapSqlParameterSource> buckets = new ArrayList<>(BUCKET_COUNT);
            for (int bucket = 0; bucket < BUCKET_COUNT; bucket++) {
                buckets.add(new MapSqlParameterSource().addValue("taskId", id).addValue("bucketNo", bucket));
            }
            jdbc.batchUpdate("insert into msg_flow_request_parse_bucket(task_id, bucket_no) values (:taskId, :bucketNo)",
                    buckets.toArray(MapSqlParameterSource[]::new));
            return id;
        });
        if (taskId == null) {
            throw new IllegalStateException("解析任务创建失败");
        }
        launcher.launch(taskId);
        return taskId;
    }

    public ParseTaskRow task(long taskId) {
        return jdbc.query("select * from msg_flow_request_parse_task where task_id = :taskId",
                new MapSqlParameterSource("taskId", taskId), rs -> rs.next() ? new ParseTaskRow(
                        rs.getLong("task_id"), rs.getDate("process_date").toLocalDate(), rs.getInt("parallelism"),
                        rs.getString("status"), rs.getInt("total_bucket_count"), rs.getInt("completed_bucket_count"),
                        rs.getLong("processed_count"), rs.getLong("success_count"), rs.getLong("error_count"),
                        rs.getString("source_table")) : null);
    }

    public void resume(long taskId) {
        jdbc.update("""
                update msg_flow_request_parse_bucket
                   set status = 'PENDING', updated_at = current_timestamp
                 where task_id = :taskId and status in ('RUNNING', 'FAILED')
                """, new MapSqlParameterSource("taskId", taskId));
        int updated = jdbc.update("""
                update msg_flow_request_parse_task
                   set status = 'CREATED', finished_at = null, error_message = null, updated_at = current_timestamp
                 where task_id = :taskId and status in ('FAILED', 'RUNNING')
                """, new MapSqlParameterSource("taskId", taskId));
        if (updated == 1) {
            launcher.launch(taskId);
        }
    }

    boolean markRunning(long taskId) {
        return jdbc.update("""
                update msg_flow_request_parse_task
                   set status = 'RUNNING', started_at = coalesce(started_at, current_timestamp), updated_at = current_timestamp
                 where task_id = :taskId and status = 'CREATED'
                """, new MapSqlParameterSource("taskId", taskId)) == 1;
    }

    void refreshCounters(long taskId) {
        jdbc.update("""
                update msg_flow_request_parse_task t
                   set completed_bucket_count = (select count(*) from msg_flow_request_parse_bucket where task_id = t.task_id and status = 'SUCCESS'),
                       processed_count = coalesce((select sum(processed_count) from msg_flow_request_parse_bucket where task_id = t.task_id), 0),
                       success_count = coalesce((select sum(success_count) from msg_flow_request_parse_bucket where task_id = t.task_id), 0),
                       error_count = coalesce((select sum(error_count) from msg_flow_request_parse_bucket where task_id = t.task_id), 0),
                       updated_at = current_timestamp
                 where task_id = :taskId
                """, new MapSqlParameterSource("taskId", taskId));
    }

    void finish(long taskId, String status, String error) {
        jdbc.update("""
                update msg_flow_request_parse_task
                   set status = :status, error_message = :error, finished_at = current_timestamp, updated_at = current_timestamp
                 where task_id = :taskId
                """, new MapSqlParameterSource().addValue("taskId", taskId).addValue("status", status).addValue("error", error));
    }

    List<Integer> runnableBuckets(long taskId) {
        return jdbc.queryForList("""
                select bucket_no from msg_flow_request_parse_bucket
                 where task_id = :taskId and status in ('PENDING', 'FAILED') order by bucket_no
                """, new MapSqlParameterSource("taskId", taskId), Integer.class);
    }

    boolean tryStartBucket(long taskId, int bucketNo) {
        return jdbc.update("""
                update msg_flow_request_parse_bucket
                   set status = 'RUNNING', attempts = attempts + 1, started_at = current_timestamp,
                       finished_at = null, error_message = null, updated_at = current_timestamp
                 where task_id = :taskId and bucket_no = :bucketNo and status in ('PENDING', 'FAILED')
                """, new MapSqlParameterSource().addValue("taskId", taskId).addValue("bucketNo", bucketNo)) == 1;
    }

    void completeBucket(long taskId, int bucketNo, ParseBucketResult result) {
        jdbc.update("""
                update msg_flow_request_parse_bucket
                   set status = 'SUCCESS', processed_count = :processedCount, success_count = :successCount,
                       error_count = :errorCount, finished_at = current_timestamp, error_message = null,
                       updated_at = current_timestamp
                 where task_id = :taskId and bucket_no = :bucketNo
                """, new MapSqlParameterSource().addValue("taskId", taskId).addValue("bucketNo", bucketNo)
                .addValue("processedCount", result.processedCount()).addValue("successCount", result.successCount())
                .addValue("errorCount", result.errorCount()));
    }

    void failBucket(long taskId, int bucketNo, String error) {
        jdbc.update("""
                update msg_flow_request_parse_bucket
                   set status = 'FAILED', error_message = :error, finished_at = current_timestamp, updated_at = current_timestamp
                 where task_id = :taskId and bucket_no = :bucketNo
                """, new MapSqlParameterSource().addValue("taskId", taskId).addValue("bucketNo", bucketNo)
                .addValue("error", error == null ? "未知错误" : error.substring(0, Math.min(2000, error.length()))));
    }

    boolean hasFailedBuckets(long taskId) {
        Integer count = jdbc.queryForObject("select count(*) from msg_flow_request_parse_bucket where task_id = :taskId and status = 'FAILED'",
                new MapSqlParameterSource("taskId", taskId), Integer.class);
        return count != null && count > 0;
    }
}
