package com.spdb.messageparse;

import java.time.LocalDate;

final class ParseSourceTable {
    private ParseSourceTable() {
    }

    static String normalize(String value) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("请输入源表或分区");
        }
        String table = value.trim();
        if (!table.matches("(?i)[A-Za-z][A-Za-z0-9_$#]{0,127}(\\.[A-Za-z][A-Za-z0-9_$#]{0,127})?(\\s+partition\\s*\\(\\s*[A-Za-z][A-Za-z0-9_$#]{0,127}\\s*\\))?")) {
            throw new IllegalArgumentException("源表仅支持表名、schema.表名或表名 partition(分区名)");
        }
        return table;
    }

    static String expression(String value, LocalDate date) {
        return normalize(value);
    }
}
