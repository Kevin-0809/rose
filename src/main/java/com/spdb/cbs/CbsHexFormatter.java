package com.spdb.cbs;

public final class CbsHexFormatter {
    private static final char[] HEX = "0123456789ABCDEF".toCharArray();

    private CbsHexFormatter() {
    }

    /**
     * 将报文转换为连续的十六进制文本，不做偏移、分组和换行等格式化处理。
     */
    public static String format(byte[] bytes) {
        if (bytes == null || bytes.length == 0) {
            return "";
        }
        StringBuilder hex = new StringBuilder(bytes.length * 2);
        for (byte item : bytes) {
            int value = item & 0xff;
            hex.append(HEX[value >>> 4]).append(HEX[value & 0x0f]);
        }
        return hex.toString();
    }
}
