package com.spdb.message.utils;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

public final class SopSerialUtils {

    private static final LocalDate BASE_DATE = LocalDate.of(2000, 1, 1);

    private static final DateTimeFormatter DATE_FORMAT =
            DateTimeFormatter.ofPattern("yyMMdd", Locale.ROOT);

    private SopSerialUtils() {
    }

    /**
     * 从纯 SOP 二进制报文中提取14位全局流水号。
     * packet[0] 必须是 SOP 的2字节长度字段的第一个字节。
     */
    public static String extractGlobalSerialNo(byte[] packet) {
        return extractGlobalSerialNo(packet, 0);
    }

    /**
     * 从指定 SOP 起始位置提取14位全局流水号。
     *
     * @param packet   包含 SOP 报文的字节数组
     * @param sopStart SOP 长度字段在数组中的起始下标；
     *                 如果存在外层通信头，传入跳过外层头之后的位置
     */
    public static String extractGlobalSerialNo(byte[] packet, int sopStart) {
        // 提取需要访问到相对偏移53，因此至少需要54字节。
        if (packet == null
                || sopStart < 0
                || sopStart > packet.length
                || packet.length - sopStart < 54) {
            throw new IllegalArgumentException("报文为空、起始位置非法或系统头数据不足");
        }

        // SYSSEQNO：相对偏移38，9字节，按三段大端无符号24位整数存储。
        int part1 = readUnsigned24(packet, sopStart + 38);
        int part2 = readUnsigned24(packet, sopStart + 41);
        int part3 = readUnsigned24(packet, sopStart + 44);

        if (part1 > 9_999_999 || part2 > 9_999_999 || part3 > 999_999) {
            throw new IllegalArgumentException("SYSSEQNO分段值超出协议范围");
        }

        String fullSerialNo = String.format(
                Locale.ROOT, "%07d%07d%06d", part1, part2, part3);

        // SYSJIOYRQ：相对偏移52，2字节，大端无符号天数。
        int days = ((packet[sopStart + 52] & 0xff) << 8)
                | (packet[sopStart + 53] & 0xff);

        String dateText;
        if (days == 0) {
            dateText = "000000";
        } else {
            LocalDate date = BASE_DATE.plusDays(days);
            if (date.getYear() > 2099) {
                throw new IllegalArgumentException("SYSJIOYRQ超出2000至2099年范围");
            }
            dateText = date.format(DATE_FORMAT);
        }

        return fullSerialNo.substring(0, 4)
                + dateText
                + fullSerialNo.substring(16, 20);
    }

    /** 读取3字节大端无符号整数，避免Java byte的符号扩展。 */
    private static int readUnsigned24(byte[] data, int offset) {
        return ((data[offset] & 0xff) << 16)
                | ((data[offset + 1] & 0xff) << 8)
                | (data[offset + 2] & 0xff);
    }
}
