package com.spdb.cbs;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class CbsHexFormatterTest {

    @Test
    void returnsEmptyTextForNullAndEmptyMessage() {
        assertThat(CbsHexFormatter.format(null)).isEmpty();
        assertThat(CbsHexFormatter.format(new byte[0])).isEmpty();
    }

    @Test
    void formatsEveryByteAsContinuousHexWithoutOffsetsOrLineBreaks() {
        byte[] bytes = new byte[17];
        for (int index = 0; index < bytes.length; index++) {
            bytes[index] = (byte) index;
        }

        String hex = CbsHexFormatter.format(bytes);

        assertThat(hex).isEqualTo("000102030405060708090A0B0C0D0E0F10");
        assertThat(hex).doesNotContain(" ", "\n");
    }
}
