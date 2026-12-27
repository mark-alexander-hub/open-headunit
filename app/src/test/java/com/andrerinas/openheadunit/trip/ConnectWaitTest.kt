package com.andrerinas.openheadunit.trip

import org.junit.Assert.assertEquals
import org.junit.Test

class ConnectWaitTest {
    private val wait = ConnectWait(0, 300_000)

    @Test fun `a unit on before its phone is timed from the phone`() {
        // 19 Dec: screen on at 0, phone at 75 s, map up at 87 s.
        wait.phoneArrived(75_000)
        assertEquals(75_000, wait.since)
    }

    @Test fun `a phone that has to try again still counts as slow`() {
        wait.phoneArrived(10_000)
        wait.phoneArrived(40_000)
        assertEquals(10_000, wait.since)
    }

    @Test fun `an arrival that came to nothing does not hold the next one back`() {
        wait.phoneArrived(10_000)
        wait.phoneArrived(400_000)
        assertEquals(400_000, wait.since)
    }

    @Test fun `a new wait takes the next arrival`() {
        wait.phoneArrived(10_000)
        wait.restart(20_000)
        assertEquals(20_000, wait.since)
        wait.phoneArrived(30_000)
        assertEquals(30_000, wait.since)
    }
}
