package com.spdb.cbs;

import java.math.BigDecimal;

public record CbsRecordRow(
        long jioyno,
        String jioyrq,
        Integer jioysj,
        String jiaoym,
        String jio1gy,
        String guiyls,
        String jioyls,
        String yycwdm,
        String chlibz,
        String jiluzt,
        BigDecimal jyzosj,
        BigDecimal maczsj
) {
}
