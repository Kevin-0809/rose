package com.spdb.messageparse;

import java.time.LocalDate;

final class ParseSourceTable {
    private ParseSourceTable() {
    }

    static String normalize(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String table = value.trim();
        if (!table.matches("[A-Za-z][A-Za-z0-9_$#]{0,127}(\\.[A-Za-z][A-Za-z0-9_$#]{0,127})?")) {
            throw new IllegalArgumentException("源表名仅支持表名或schema.表名，不允许空格、引号及SQL片段");
        }
        return table;
    }

    static String expression(String value, LocalDate date) {
        String table = normalize(value);
        return table == null ? "msg_flow_log_request partition (p" + date.toString().replace("-", "") + ")" : table;
    }
}
