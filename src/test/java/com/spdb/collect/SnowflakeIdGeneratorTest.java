package com.spdb.collect;

import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SnowflakeIdGeneratorTest {

    @Test
    void generatesStrictlyIncreasingUniqueIds() {
        SnowflakeIdGenerator generator = new SnowflakeIdGenerator(0, 0);
        Set<Long> ids = new HashSet<>();
        long previous = -1L;

        for (int index = 0; index < 10_000; index++) {
            long id = generator.nextId();
            assertThat(id).isPositive().isGreaterThan(previous);
            assertThat(ids.add(id)).isTrue();
            previous = id;
        }
    }

    @Test
    void rejectsOutOfRangeWorkerId() {
        assertThatThrownBy(() -> new SnowflakeIdGenerator(32, 0))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("workerId");
    }

    @Test
    void rejectsOutOfRangeDatacenterId() {
        assertThatThrownBy(() -> new SnowflakeIdGenerator(0, 32))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("datacenterId");
    }
}
