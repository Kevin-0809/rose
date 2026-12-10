package com.spdb.cbs;

import org.springframework.util.StringUtils;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

public record CbsRecordSearch(
        String jioyno,
        String dateFrom,
        String dateTo,
        String tranCodes,
        String responseCategory,
        String tellerNo,
        String guiyls,
        String jioyls
) {
    public static final String RESPONSE_ALL = "ALL";
    public static final String RESPONSE_SUCCESS = "SUCCESS";
    public static final String RESPONSE_FAILED = "FAILED";

    private static final int MAX_TRAN_CODE_COUNT = 500;
    private static final int MAX_TELLER_LENGTH = 8;
    private static final int MAX_SERIAL_LENGTH = 12;
    private static final DateTimeFormatter DATE_FORMAT = DateTimeFormatter.BASIC_ISO_DATE;

    public static CbsRecordSearch empty() {
        return new CbsRecordSearch("", "", "", "", RESPONSE_ALL, "", "", "");
    }

    public String cleanJioyno() {
        return clean(jioyno);
    }

    public String cleanDateFrom() {
        return clean(dateFrom);
    }

    public String cleanDateTo() {
        return clean(dateTo);
    }

    public String cleanTranCodes() {
        return clean(tranCodes);
    }

    public String cleanResponseCategory() {
        String value = clean(responseCategory);
        return value == null ? RESPONSE_ALL : value.toUpperCase(Locale.ROOT);
    }

    public String cleanTellerNo() {
        return clean(tellerNo);
    }

    public String cleanGuiyls() {
        return clean(guiyls);
    }

    public String cleanJioyls() {
        return clean(jioyls);
    }

    public List<String> tranCodeList() {
        String value = cleanTranCodes();
        if (value == null) {
            return List.of();
        }
        Set<String> codes = new LinkedHashSet<>();
        for (String part : value.split("[,，;；\\s]+")) {
            String code = part.trim();
            if (!code.isEmpty()) {
                codes.add(code.toUpperCase(Locale.ROOT));
            }
        }
        return new ArrayList<>(codes);
    }

    public String validationError() {
        String jioynoValue = cleanJioyno();
        if (jioynoValue != null && !jioynoValue.matches("\\d{1,18}")) {
            return "流水序号必须是数字";
        }
        String from = cleanDateFrom();
        if (from != null && !isValidDate(from)) {
            return "交易日期起始格式必须是 YYYYMMDD";
        }
        String to = cleanDateTo();
        if (to != null && !isValidDate(to)) {
            return "交易日期结束格式必须是 YYYYMMDD";
        }
        if (from != null && to != null && from.compareTo(to) > 0) {
            return "交易日期起始不能大于结束";
        }
        List<String> codes = tranCodeList();
        if (codes.size() > MAX_TRAN_CODE_COUNT) {
            return "四位交易码不能超过" + MAX_TRAN_CODE_COUNT + "个";
        }
        for (String code : codes) {
            if (!code.matches("[0-9A-Z]{4}")) {
                return "交易码必须是四位字母或数字：" + code;
            }
        }
        String category = cleanResponseCategory();
        if (!RESPONSE_ALL.equals(category)
                && !RESPONSE_SUCCESS.equals(category)
                && !RESPONSE_FAILED.equals(category)) {
            return "响应码类别不合法";
        }
        if (length(cleanTellerNo()) > MAX_TELLER_LENGTH) {
            return "柜员号不能超过" + MAX_TELLER_LENGTH + "个字符";
        }
        if (length(cleanGuiyls()) > MAX_SERIAL_LENGTH) {
            return "柜员流水不能超过" + MAX_SERIAL_LENGTH + "个字符";
        }
        if (length(cleanJioyls()) > MAX_SERIAL_LENGTH) {
            return "交易流水不能超过" + MAX_SERIAL_LENGTH + "个字符";
        }
        return null;
    }

    private static boolean isValidDate(String value) {
        if (!value.matches("\\d{8}")) {
            return false;
        }
        try {
            LocalDate.parse(value, DATE_FORMAT);
            return true;
        } catch (DateTimeParseException ex) {
            return false;
        }
    }

    private static int length(String value) {
        return value == null ? 0 : value.length();
    }

    private static String clean(String value) {
        return StringUtils.hasText(value) ? value.trim() : null;
    }
}
