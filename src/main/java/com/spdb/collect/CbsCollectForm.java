package com.spdb.collect;

import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

public record CbsCollectForm(
        String sourceIp,
        String jioyno,
        String tranCodes,
        String responseCategory
) {
    public static final String CATEGORY_SUCCESS = "SUCCESS";
    public static final String CATEGORY_ALL = "ALL";

    private static final int MAX_SOURCE_IP_LENGTH = 64;
    private static final int MAX_TRAN_CODE_COUNT = 500;

    public static CbsCollectForm empty() {
        return new CbsCollectForm("", "", "", CATEGORY_SUCCESS);
    }

    public String cleanSourceIp() {
        return clean(sourceIp);
    }

    public String cleanJioyno() {
        return clean(jioyno);
    }

    public Long jioynoValue() {
        String value = cleanJioyno();
        return value == null ? null : Long.parseLong(value);
    }

    public String cleanResponseCategory() {
        String value = clean(responseCategory);
        return value == null ? CATEGORY_SUCCESS : value.toUpperCase(Locale.ROOT);
    }

    public boolean successOnly() {
        return CATEGORY_SUCCESS.equals(cleanResponseCategory());
    }

    public List<String> tranCodeList() {
        if (!StringUtils.hasText(tranCodes)) {
            return List.of();
        }
        Set<String> codes = new LinkedHashSet<>();
        for (String part : tranCodes.split("[,，;；\\s]+")) {
            String code = part.trim();
            if (!code.isEmpty()) {
                codes.add(code.toUpperCase(Locale.ROOT));
            }
        }
        return new ArrayList<>(codes);
    }

    public String validationError() {
        String ip = cleanSourceIp();
        if (ip == null) {
            return "来源IP不能为空";
        }
        if (ip.length() > MAX_SOURCE_IP_LENGTH) {
            return "来源IP不能超过" + MAX_SOURCE_IP_LENGTH + "个字符";
        }
        String jioynoValue = cleanJioyno();
        if (jioynoValue != null && !jioynoValue.matches("\\d{1,18}")) {
            return "流水序号必须是数字，且不超过18位";
        }
        List<String> codes = tranCodeList();
        if (jioynoValue == null && codes.isEmpty()) {
            return "请填写流水序号或四位交易码";
        }
        if (codes.size() > MAX_TRAN_CODE_COUNT) {
            return "四位交易码不能超过" + MAX_TRAN_CODE_COUNT + "个";
        }
        for (String code : codes) {
            if (!code.matches("[0-9A-Z]{4}")) {
                return "交易码必须是四位字母或数字：" + code;
            }
        }
        String category = cleanResponseCategory();
        if (!CATEGORY_SUCCESS.equals(category) && !CATEGORY_ALL.equals(category)) {
            return "响应码类别不合法";
        }
        return null;
    }

    private static String clean(String value) {
        return StringUtils.hasText(value) ? value.trim() : null;
    }
}
