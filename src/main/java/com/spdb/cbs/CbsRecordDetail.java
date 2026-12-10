package com.spdb.cbs;

import java.math.BigDecimal;

public record CbsRecordDetail(
        long jioyno,
        String jioyrq,
        Integer jioysj,
        String jiaoym,
        String jio1gy,
        String guiyls,
        String jioyls,
        String chlibz,
        BigDecimal jyzosj,
        BigDecimal maczsj,
        String yngyjg,
        String zhngdh,
        String yycwdm,
        String jiluzt,
        String txnCodePreview,
        int messageLength,
        String globalSeqNo,
        String globalSeqError,
        String hexMessage
) {
}
