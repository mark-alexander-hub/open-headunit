package com.andrerinas.openheadunit.connection.wifi.scan

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ScanPauseKeeperTest {

    /** The unit: [scanning] is the real state, which the app itself can never read. */
    private class Unit_(private val scope: TestScope) {
        var pending = false
        var scanning = true
        var route = true
        /** The command does its work, but its answer is lost. */
        var losesAnswer = false
        var fails = false
        var takesMs = 0L
        val sent = mutableListOf<Pair<Boolean, Long>>()
        val keeper = ScanPauseKeeper({ pending }, { pending = it }, { route }, { enable ->
            delay(takesMs)
            sent += enable to scope.currentTime
            if (!fails) scanning = enable
            !fails && !losesAnswer
        })
    }

    @Test fun `an off whose answer is lost is still undone`() = runTest {
        val unit = Unit_(this).apply { losesAnswer = true }
        val hold = launch { unit.keeper.hold() }
        runCurrent()
        hold.cancel()
        assertFalse(unit.scanning)
        assertTrue("the only record that it may be off", unit.pending)
        unit.losesAnswer = false
        unit.keeper.restore()
        assertTrue(unit.scanning)
        assertFalse(unit.pending)
    }

    @Test fun `a failed pause is tried again during the same drive, then renewed`() = runTest {
        val unit = Unit_(this).apply { fails = true }
        val hold = launch { unit.keeper.hold() }
        runCurrent()
        assertTrue(unit.scanning)
        unit.fails = false
        advanceTimeBy(5_001)
        assertFalse(unit.scanning)
        advanceTimeBy(ScanControlRenewal.INTERVAL_MS)
        assertEquals(3, unit.sent.size)
        hold.cancel()
    }

    @Test fun `a failed restore is tried again, and stays pending when it never works`() = runTest {
        val unit = Unit_(this).apply { pending = true; scanning = false; fails = true }
        val restore = launch { unit.keeper.restore() }
        runCurrent()
        assertTrue(unit.pending)
        unit.fails = false
        advanceTimeBy(5_001)
        assertTrue(unit.scanning)
        assertFalse(unit.pending)
        assertTrue(restore.isCompleted)

        unit.pending = true
        unit.fails = true
        unit.keeper.restore()
        assertTrue("left for the next session or start", unit.pending)
    }

    @Test fun `without a route nothing is sent and nothing is owed`() = runTest {
        val unit = Unit_(this).apply { route = false }
        val hold = launch { unit.keeper.hold() }
        advanceTimeBy(60_000)
        hold.cancel()
        assertTrue(unit.sent.isEmpty())
        assertFalse(unit.pending)
        unit.keeper.restore()
        assertTrue(unit.sent.isEmpty())
    }

    @Test fun `a session that ends while its pause still waits leaves the searches on`() = runTest {
        val unit = Unit_(this).apply { pending = true; scanning = false; takesMs = 1_000 }
        launch { unit.keeper.restore() }
        runCurrent()
        val hold = launch { unit.keeper.hold() } // waits for the restore under way
        runCurrent()
        hold.cancel()
        launch { unit.keeper.restore() }
        advanceTimeBy(10_000)
        assertTrue(unit.scanning)
        assertFalse(unit.pending)
        assertEquals(listOf(true), unit.sent.map { it.first })
    }

    @Test fun `a pause under way when the session ends is finished and then undone`() = runTest {
        val unit = Unit_(this).apply { takesMs = 1_000 }
        val hold = launch { unit.keeper.hold() }
        runCurrent()
        hold.cancel()
        launch { unit.keeper.restore() }
        advanceTimeBy(10_000)
        assertEquals(listOf(false, true), unit.sent.map { it.first })
        assertTrue(unit.scanning)
        assertFalse(unit.pending)
    }
}
