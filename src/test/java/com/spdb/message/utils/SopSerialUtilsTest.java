package com.spdb.message.utils;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SopSerialUtilsTest {

    @Test
    void extractsSerialNumberAndZeroDate() {
        byte[] packet = packet(1, 2, 3, 0);

        assertThat(SopSerialUtils.extractGlobalSerialNo(packet))
                .isEqualTo("00000000000003");
    }

    @Test
    void extractsSerialNumberAndProtocolDate() {
        byte[] packet = packet(1, 2, 3, 9132);

        assertThat(SopSerialUtils.extractGlobalSerialNo(packet))
                .isEqualTo("00002501010003");
    }

    @Test
    void supportsOuterHeaderOffset() {
        byte[] payload = packet(1, 2, 3, 9132);
        byte[] wrapped = new byte[payload.length + 4];
        System.arraycopy(payload, 0, wrapped, 4, payload.length);

        assertThat(SopSerialUtils.extractGlobalSerialNo(wrapped, 4))
                .isEqualTo("00002501010003");
    }

    @Test
    void rejectsPacketShorterThanSystemHeader() {
        assertThatThrownBy(() -> SopSerialUtils.extractGlobalSerialNo(new byte[10]))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("系统头数据不足");
    }

    @Test
    void rejectsNullPacket() {
        assertThatThrownBy(() -> SopSerialUtils.extractGlobalSerialNo(null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static byte[] packet(int part1, int part2, int part3, int days) {
        byte[] packet = new byte[64];
        writeUnsigned24(packet, 38, part1);
        writeUnsigned24(packet, 41, part2);
        writeUnsigned24(packet, 44, part3);
        packet[52] = (byte) ((days >>> 8) & 0xff);
        packet[53] = (byte) (days & 0xff);
        return packet;
    }

    private static void writeUnsigned24(byte[] data, int offset, int value) {
        data[offset] = (byte) ((value >>> 16) & 0xff);
        data[offset + 1] = (byte) ((value >>> 8) & 0xff);
        data[offset + 2] = (byte) (value & 0xff);
    }
}
