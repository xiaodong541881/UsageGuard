package com.usageguard.core.probe

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class NotedCallTest {

    @Test
    fun parsesAndroid11FourArgumentLayout() {
        val call = NotedCall.parse(arrayOf<Any?>("android:camera", 10234, "com.demo", 0))
        assertEquals("android:camera", call.op)
        assertEquals(10234, call.uid)
        assertEquals("com.demo", call.pkg)
        assertNull(call.attribution)
        assertNull(call.flags)
        assertEquals(0, call.result)
    }

    @Test
    fun parsesSixAndSevenArgumentLayouts() {
        val six = NotedCall.parse(arrayOf<Any?>("android:camera", 10234, "com.demo", "vibrate", 7, 1))
        assertEquals("vibrate", six.attribution)
        assertEquals(7, six.flags)
        assertEquals(1, six.result)

        val seven = NotedCall.parse(arrayOf<Any?>("android:camera", 10234, "com.demo", null, 0, 24, 0))
        assertNull(seven.attribution)
        assertEquals(24, seven.flags)
        assertEquals(0, seven.result)

        val coded = NotedCall.parse(arrayOf<Any?>(65, 10234, "com.demo", null, 0, 3, 2))
        assertEquals(65, coded.op)
        assertEquals(3, coded.flags)
        assertEquals(2, coded.result)
    }

    @Test
    fun rejectsUnexpectedArity() {
        assertThrows(IllegalArgumentException::class.java) {
            NotedCall.parse(arrayOf<Any?>("android:camera", 10234, "com.demo"))
        }
        assertThrows(IllegalArgumentException::class.java) {
            NotedCall.parse(arrayOf<Any?>("android:camera", 10234, "com.demo", null, 1))
        }
    }
}