package com.wangshaojie.libretv;

import androidx.media3.common.C;
import org.junit.Test;
import static org.junit.Assert.*;

public final class ParallelRangeDataSourceTest {
    @Test public void parsesValidContentRangeTotalLength() {
        assertEquals(5368709120L, ParallelRangeDataSource.parseTotalLength("bytes 0-2097151/5368709120"));
        assertEquals(12345678L, ParallelRangeDataSource.parseTotalLength("bytes 2097152-4194303/12345678"));
        assertEquals(C.LENGTH_UNSET, ParallelRangeDataSource.parseTotalLength("bytes 0-100/*"));
        assertEquals(C.LENGTH_UNSET, ParallelRangeDataSource.parseTotalLength(null));
        assertEquals(C.LENGTH_UNSET, ParallelRangeDataSource.parseTotalLength("invalid"));
    }
}
