package com.maxrave.data.search

import com.maxrave.domain.data.model.searchResult.SearchOutcome
import com.maxrave.domain.data.model.searchResult.SearchPriority.BACKGROUND
import com.maxrave.domain.data.model.searchResult.SearchPriority.USER
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class SearchGateTest {
    private class Refused : Exception("403")

    private var clock = 1_000_000L
    private var sent = 0
    private val gate = SearchGate(now = { clock }, spacingMs = 0, isRefusal = { it is Refused })

    private fun ok(): suspend () -> Result<String> = { sent++; Result.success("songs") }

    private fun refused(): suspend () -> Result<String> = { sent++; Result.failure(Refused()) }

    @Test
    fun aRefusalStopsTheAppsOwnSearchesWithoutSendingThem() =
        runBlocking {
            assertEquals(SearchOutcome.Blocked, gate.search(BACKGROUND, refused()))
            repeat(50) { assertEquals(SearchOutcome.Blocked, gate.search(BACKGROUND, ok())) }
            assertEquals(1, sent)
        }

    @Test
    fun aSearchSomeoneTypedIsTriedAnywayAndEndsThePauseWhenItGetsThrough() =
        runBlocking {
            gate.search(BACKGROUND, refused())
            clock += 1_000
            assertIs<SearchOutcome.Found<String>>(gate.search(USER, ok()))
            assertIs<SearchOutcome.Found<String>>(gate.search(BACKGROUND, ok()))
            assertEquals(3, sent)
        }

    @Test
    fun thePauseEndsAndTheNextOneIsLonger() =
        runBlocking {
            gate.search(BACKGROUND, refused())
            clock += SearchGate.FIRST_PAUSE_MS + 1
            gate.search(BACKGROUND, refused())
            clock += SearchGate.FIRST_PAUSE_MS + 1
            assertEquals(SearchOutcome.Blocked, gate.search(BACKGROUND, ok()))
            clock += SearchGate.FIRST_PAUSE_MS
            assertIs<SearchOutcome.Found<String>>(gate.search(BACKGROUND, ok()))
            assertEquals(3, sent)
        }

    @Test
    fun beingOfflineIsNotARefusal() =
        runBlocking {
            assertIs<SearchOutcome.Failed>(gate.search(BACKGROUND) { Result.failure<String>(Exception("offline")) })
            assertIs<SearchOutcome.Found<String>>(gate.search(BACKGROUND, ok()))
            Unit
        }
}
