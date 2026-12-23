package com.usageguard.ui.common

import org.junit.Assert.assertEquals
import org.junit.Test

/** niceTickMax 纯函数用例：纵轴取整必须不小于最大值且档位稀疏（1/2/2.5/5 × 10^k）。 */
class UsageCommonTest {

    @Test
    fun `nice tick max rounds up to nice steps`() {
        assertEquals(1, niceTickMax(0))
        assertEquals(1, niceTickMax(1))
        assertEquals(2, niceTickMax(2))
        assertEquals(5, niceTickMax(3))
        assertEquals(5, niceTickMax(4))
        assertEquals(5, niceTickMax(5))
        assertEquals(10, niceTickMax(9))
        assertEquals(25, niceTickMax(24))
        assertEquals(25, niceTickMax(25))
        assertEquals(50, niceTickMax(26))
        assertEquals(50, niceTickMax(40))
        assertEquals(200, niceTickMax(120))
        assertEquals(250, niceTickMax(229)) // 2.5 档：229 → 250 而非 500
        assertEquals(250, niceTickMax(249))
        assertEquals(250, niceTickMax(250))
        assertEquals(500, niceTickMax(251))
        assertEquals(500, niceTickMax(310))
        assertEquals(1000, niceTickMax(520))
    }

    @Test
    fun `nice tick max never below max`() {
        listOf(1, 2, 3, 7, 13, 27, 55, 101, 229, 333, 477, 991).forEach { m ->
            val t = niceTickMax(m)
            assert(t >= m) { "niceTickMax($m) = $t < max" }
        }
    }
}
