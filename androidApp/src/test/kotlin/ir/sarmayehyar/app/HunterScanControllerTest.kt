package ir.sarmayehyar.app

import ir.sarmayehyar.data.provider.ClientTypeDailyActivity
import ir.sarmayehyar.data.provider.InstrumentDetails
import ir.sarmayehyar.data.provider.MarketWatchQuery
import ir.sarmayehyar.data.provider.MarketWatchQuote
import ir.sarmayehyar.data.provider.ProviderFailure
import ir.sarmayehyar.data.provider.ProviderFailureKind
import ir.sarmayehyar.data.provider.ProviderResult
import ir.sarmayehyar.domain.CandleInterval
import ir.sarmayehyar.domain.HunterFlowSource
import ir.sarmayehyar.domain.HunterFlowValueBasis
import ir.sarmayehyar.domain.InstrumentId
import ir.sarmayehyar.domain.InstrumentTradingAssessment
import ir.sarmayehyar.domain.InstrumentTradingCondition
import ir.sarmayehyar.domain.MarketCandle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.util.concurrent.CountDownLatch

class HunterScanControllerTest {
    private val now = Instant.parse("2026-12-23T09:00:00Z")

    @Test
    fun officialTradingStatusExcludesHaltedAndNoTradeSymbolsButRetainsUnknown() {
        val gateway =
            FakeHunterGateway().apply {
                tradingAssessmentOverride = { instrumentId ->
                    val condition =
                        when (instrumentId.value) {
                            "INS1" -> InstrumentTradingCondition.HALTED
                            "INS2" -> InstrumentTradingCondition.NO_TRADES
                            else -> InstrumentTradingCondition.INACTIVE_OR_UNKNOWN
                        }
                    ProviderResult.Success(
                        InstrumentTradingAssessment(
                            instrumentId = instrumentId,
                            condition = condition,
                            assessedAt = now,
                            evidenceTime = now,
                            source = "TSETMC",
                            reason = "test assessment",
                            activityObservedAt = now,
                            statusObservedAt = now,
                        ),
                        now,
                    )
                }
            }
        val states = mutableListOf<HunterScanUiState>()
        val controller = HunterScanController(gateway, states::add, FakeTimeoutScheduler())
        controller.parallelism = 3
        controller.scan()
        gateway.marketWatchCallback!!(
            ProviderResult.Success(
                (1..3).map { quote(it, it.toLong() * 60_000_000_000L) },
                now,
            ),
        )

        assertEquals(setOf("INS3"), states.last().candidates.map { it.instrumentId.value }.toSet())
        assertEquals(2, states.last().skippedCount)
        assertEquals(1, states.last().tradingStatusUnknownCount)
        assertTrue(gateway.flowRequests.none { it.value == "INS1" || it.value == "INS2" })
        assertEquals("INS3", gateway.flowRequests.single().value)
        assertEquals(
            InstrumentTradingCondition.INACTIVE_OR_UNKNOWN,
            states.last().candidates.single().tradingAssessment?.condition,
        )
    }

    @Test
    fun fundamentalFirstFilterLimitsTechnicalAndFlowStagesButKeepsFullCodalUniverse() {
        val gateway = FakeHunterGateway()
        val states = mutableListOf<HunterScanUiState>()
        val controller = HunterScanController(gateway, states::add, FakeTimeoutScheduler())
        controller.fundamentalFirstAllowedSymbols = setOf("SYMB")
        controller.scan()
        gateway.marketWatchCallback!!(
            ProviderResult.Success(
                (1..3).map { quote(it, it.toLong() * 60_000_000_000L) },
                now,
            ),
        )

        assertEquals(listOf("INS1"), gateway.candleRequests.map { it.value })
        assertEquals(listOf("INS1"), gateway.flowRequests.map { it.value })
        assertEquals(3, states.last().universeCount)
        assertEquals(setOf("SYMB", "SYMC", "SYMD"), states.last().fundamentalSymbols.toSet())
    }

    @Test
    fun scanEvaluatesEveryEligibleMarketSymbolWithoutAnEightSymbolCap() {
        val gateway = FakeHunterGateway()
        val states = mutableListOf<HunterScanUiState>()
        val controller = HunterScanController(gateway, states::add, FakeTimeoutScheduler())
        controller.scan()
        gateway.marketWatchCallback!!(ProviderResult.Success((1..24).map { quote(it, it.toLong() * 60_000_000_000L) }, now))

        assertEquals(24, gateway.candleRequests.size)
        assertEquals((1..24).map { "INS$it" }.toSet(), gateway.candleRequests.map { it.value }.toSet())
        assertEquals(24, gateway.flowRequests.size)
        assertEquals(24, states.last().universeCount)
        assertEquals(24, states.last().evaluatedCount)
        assertEquals(0, states.last().skippedCount)
        assertEquals(
            (1..24).map { "SYM" + ('A' + it) }.toSet(),
            states.last().fundamentalSymbols.toSet(),
        )
        assertTrue(gateway.detailsRequests.isEmpty())
        val provenance = states.last().candidates.first().provenance!!
        assertEquals(now, provenance.marketWatchReceivedAt)
        assertEquals(20261223, provenance.marketWatchEventDate)
        assertEquals(123045, provenance.marketWatchEventTime)
        assertEquals(now, provenance.candlesReceivedAt)
        assertEquals(now, provenance.clientFlowReceivedAt)
        assertEquals(LocalDate.parse("2026-12-23"), provenance.clientFlowTradingDate)
        assertEquals(HunterFlowSource.DAILY_CLIENT_TYPE_HISTORY, provenance.clientFlowSource)
        assertEquals(HunterFlowValueBasis.PROVIDER_REPORTED, provenance.clientFlowValueBasis)
        assertFalse(states.last().loading)
    }

    @Test
    fun codalFundamentalUniverseIncludesSymbolsWithoutCurrentTurnover() {
        val gateway = FakeHunterGateway()
        val states = mutableListOf<HunterScanUiState>()
        val controller = HunterScanController(gateway, states::add, FakeTimeoutScheduler())
        controller.scan()
        gateway.marketWatchCallback!!(
            ProviderResult.Success(
                listOf(
                    quote(1, 60_000_000_000L),
                    quote(2, 0L, volume = 0L),
                ),
                now,
            ),
        )

        assertEquals(1, gateway.candleRequests.size)
        assertEquals("INS1", gateway.candleRequests.single().value)
        assertEquals(2, states.last().universeCount)
        assertEquals(setOf("SYMB", "SYMC"), states.last().fundamentalSymbols.toSet())
    }

    @Test
    fun clientFlowTradingDateComesFromItsDailyRowNotMarketWatchEventDate() {
        val gateway =
            FakeHunterGateway().apply {
                flowOverride =
                    ProviderResult.Success(
                        listOf(validFlow(LocalDate.parse("2026-12-22"))),
                        now,
                    )
            }
        val states = mutableListOf<HunterScanUiState>()
        val controller = HunterScanController(gateway, states::add, FakeTimeoutScheduler())
        controller.scan()
        gateway.marketWatchCallback!!(
            ProviderResult.Success(
                listOf(quote(1, 60_000_000_000L).copy(eventDate = 20261223)),
                now,
            ),
        )

        val provenance = states.last().candidates.single().provenance!!
        assertEquals(LocalDate.parse("2026-12-22"), provenance.clientFlowTradingDate)
        assertEquals(HunterFlowSource.DAILY_CLIENT_TYPE_HISTORY, provenance.clientFlowSource)
        assertEquals(HunterFlowValueBasis.PROVIDER_REPORTED, provenance.clientFlowValueBasis)
    }

    @Test
    fun technicalStageRejectsUnqualifiedSymbolsBeforeRequestingClientFlow() {
        val gateway = FakeHunterGateway()
        val states = mutableListOf<HunterScanUiState>()
        val controller = HunterScanController(gateway, states::add, FakeTimeoutScheduler())
        controller.mode = ir.sarmayehyar.domain.HunterMode.ABOVE_PEAK
        controller.scan()
        gateway.marketWatchCallback!!(
            ProviderResult.Success(listOf(quote(1, 60_000_000_000L)), now),
        )

        assertEquals(1, gateway.candleRequests.size)
        assertTrue(gateway.flowRequests.isEmpty())
        assertEquals(0, states.last().technicalCandidateCount)
        assertEquals(0, states.last().flowEvaluatedCount)
        assertFalse(states.last().loading)
        assertTrue(states.last().error?.contains("غربال تکنیکال") == true)
    }

    @Test
    fun selectedIndustryLoadsDetailsLazilyAndFiltersScoredCandidates() {
        val gateway = FakeHunterGateway()
        gateway.detailsOverride = { id ->
            ProviderResult.Success(
                instrumentDetails(
                    id,
                    if (id.value == "INS1") "محصولات شیمیایی" else "فلزات اساسی",
                ),
                now,
            )
        }
        val states = mutableListOf<HunterScanUiState>()
        val controller = HunterScanController(gateway, states::add, FakeTimeoutScheduler())
        controller.selectedIndustryName = "شاخص گروه محصولات شیمیایی"
        controller.scan()
        gateway.marketWatchCallback!!(
            ProviderResult.Success(
                listOf(quote(1, 60_000_000_000L), quote(2, 60_000_000_000L)),
                now,
            ),
        )

        assertEquals(listOf("INS1", "INS2"), gateway.detailsRequests.map { it.value })
        assertEquals(listOf("SYMB"), states.last().candidates.map { it.symbol })
        assertEquals(1, states.last().skippedCount)
        assertFalse(states.last().loading)
    }

    @Test
    fun duplicateMarketWatchRowsForOneInstrumentAreEvaluatedOnlyOnce() {
        val gateway = FakeHunterGateway()
        val states = mutableListOf<HunterScanUiState>()
        val controller = HunterScanController(gateway, states::add, FakeTimeoutScheduler())
        controller.scan()
        val duplicate = quote(1, 60_000_000_000L).copy(symbol = "DUPLICATE")
        gateway.marketWatchCallback!!(
            ProviderResult.Success(
                listOf(quote(1, 60_000_000_000L), duplicate, quote(2, 60_000_000_000L)),
                now,
            ),
        )

        assertEquals(listOf("INS1", "INS2"), gateway.candleRequests.map { it.value })
        assertEquals(listOf("INS1", "INS2"), gateway.flowRequests.map { it.value })
        assertEquals(2, states.last().evaluatedCount)
        assertEquals(0, states.last().skippedCount)
    }

    @Test
    fun liveMarketWatchPriceIsPassedIntoHunterScoring() {
        val gateway = FakeHunterGateway()
        val states = mutableListOf<HunterScanUiState>()
        val controller = HunterScanController(gateway, states::add, FakeTimeoutScheduler())        controller.scan()
        gateway.marketWatchCallback!!(
            ProviderResult.Success(
                listOf(
                    quote(1, 60_000_000_000L).copy(
                        lastTradePrice = BigDecimal("110"),
                        closingPrice = BigDecimal("109"),
                        minimumPrice = BigDecimal("108"),
                        maximumPrice = BigDecimal("111"),
                    ),
                ),
                now,
            ),
        )
        assertEquals(1, gateway.candleRequests.size)
        assertTrue(states.last().candidates.isNotEmpty())
        assertEquals(110.0, states.last().candidates.first().lastPrice, 0.0001)
    }

    @Test
    fun missingMarketWatchTurnoverFallsBackToDailyHistoryTurnover() {
        val gateway = FakeHunterGateway()
        gateway.candleOverride = { id ->
            ProviderResult.Success(
                candles(id).map { it.copy(tradedValueRial = BigDecimal("1000000000")) },
                now,
            )
        }
        val states = mutableListOf<HunterScanUiState>()
        val controller = HunterScanController(gateway, states::add, FakeTimeoutScheduler())
        controller.scan()
        gateway.marketWatchCallback!!(
            ProviderResult.Success(
                listOf(quote(1, 0).copy(tradedValueRial = null)),
                now,
            ),
        )

        assertEquals(1, states.last().evaluatedCount)
        assertEquals(0, states.last().skippedCount)
        assertEquals(1_000_000_000.0, states.last().candidates.single().turnoverRial, 0.0001)
    }

    @Test
    fun outOfRangeLiveQuotePriceIsNotSilentlyReplacedByHistoricalPrice() {
        val gateway = FakeHunterGateway()
        val states = mutableListOf<HunterScanUiState>()
        val controller = HunterScanController(gateway, states::add, FakeTimeoutScheduler())
        controller.scan()
        gateway.marketWatchCallback!!(
            ProviderResult.Success(
                listOf(
                    quote(1, 60_000_000_000L).copy(
                        lastTradePrice = BigDecimal("112"),
                        closingPrice = BigDecimal("109"),
                        minimumPrice = BigDecimal("108"),
                        maximumPrice = BigDecimal("111"),
                    ),
                ),
                now,
            ),
        )

        assertTrue(states.last().candidates.isEmpty())
        assertEquals(1, states.last().skippedCount)
    }

    @Test
    fun zeroLiveQuotePriceIsRejectedInsteadOfFallingBackToHistory() {
        val gateway = FakeHunterGateway()
        val states = mutableListOf<HunterScanUiState>()
        val controller = HunterScanController(gateway, states::add, FakeTimeoutScheduler())
        controller.scan()
        gateway.marketWatchCallback!!(
            ProviderResult.Success(
                listOf(
                    quote(1, 60_000_000_000L).copy(
                        lastTradePrice = BigDecimal.ZERO,
                        closingPrice = BigDecimal("109"),
                        minimumPrice = BigDecimal("108"),
                        maximumPrice = BigDecimal("111"),
                    ),
                ),
                now,
            ),
        )

        assertTrue(states.last().candidates.isEmpty())
        assertEquals(1, states.last().skippedCount)
    }

    @Test
    fun synchronousMarketWatchExceptionEndsLoading() {
        val gateway = FakeHunterGateway().apply { throwMarketWatch = true }
        val states = mutableListOf<HunterScanUiState>()
        HunterScanController(gateway, states::add, FakeTimeoutScheduler()).scan()
        assertFalse(states.last().loading)
        assertEquals("دریافت اطلاعات بازار ناموفق بود", states.last().error)
    }

    @Test
    fun synchronousCandleExceptionSkipsSymbolAndFinishesScan() {
        val gateway = FakeHunterGateway().apply { throwCandles = true }
        val states = mutableListOf<HunterScanUiState>()
        val controller = HunterScanController(gateway, states::add, FakeTimeoutScheduler())
        controller.scan()
        gateway.marketWatchCallback!!(ProviderResult.Success(listOf(quote(1, 60_000_000_000L)), now))
        assertEquals(1, states.last().skippedCount)
        assertFalse(states.last().loading)
        assertTrue(gateway.flowRequests.isEmpty())
    }

    @Test
    fun synchronousClientFlowExceptionKeepsSymbolWithNeutralFlowScore() {
        val gateway = FakeHunterGateway().apply { throwFlow = true }
        val states = mutableListOf<HunterScanUiState>()
        val controller = HunterScanController(gateway, states::add, FakeTimeoutScheduler())
        controller.scan()
        gateway.marketWatchCallback!!(ProviderResult.Success(listOf(quote(1, 60_000_000_000L)), now))
        assertEquals(1, states.last().evaluatedCount)
        assertEquals(0, states.last().skippedCount)
        assertTrue(states.last().candidates.isNotEmpty())
        assertEquals(50.0, states.last().candidates.first().breakdown.flow, 0.0001)
        assertFalse(states.last().loading)
    }

    @Test
    fun marketWatchFailureIsReportedWithoutStartingSymbolRequests() {
        val gateway = FakeHunterGateway()
        val states = mutableListOf<HunterScanUiState>()
        val controller = HunterScanController(gateway, states::add, FakeTimeoutScheduler())
        controller.scan()
        gateway.marketWatchCallback!!(
            ProviderResult.Failure(
                ProviderFailure(ProviderFailureKind.NETWORK, "offline", now, retryable = true),
            ),
        )

        assertEquals("offline", states.last().error)
        assertFalse(states.last().loading)
        assertTrue(gateway.candleRequests.isEmpty())
        assertTrue(gateway.flowRequests.isEmpty())
    }

    @Test
    fun mostTradedSymbolsAreScannedFirst() {
        val gateway = FakeHunterGateway()
        val controller = HunterScanController(gateway, {}, FakeTimeoutScheduler())
        controller.scan()
        gateway.marketWatchCallback!!(
            ProviderResult.Success(
                listOf(quote(1, 100, volume = 10), quote(2, 100, volume = 500)),
                now,
            ),
        )

        assertEquals("INS2", gateway.candleRequests.first().value)
    }

    @Test
    fun marketSymbolsContainingLatinOrPersianDigitsRemainEligible() {
        val gateway = FakeHunterGateway()
        val states = mutableListOf<HunterScanUiState>()
        val controller = HunterScanController(gateway, states::add, FakeTimeoutScheduler())
        val latinDigits = quote(1, 60_000_000_000L).copy(symbol = "FUND123")
        val persianDigits = quote(2, 60_000_000_000L).copy(symbol = "اخزا۱۴۰۶")
        val ordinarySymbol = quote(3, 60_000_000_000L).copy(symbol = "FUND")
        controller.scan()
        gateway.marketWatchCallback!!(
            ProviderResult.Success(listOf(latinDigits, persianDigits, ordinarySymbol), now),
        )

        assertEquals(
            setOf("INS1", "INS2", "INS3"),
            gateway.candleRequests.map { it.value }.toSet(),
        )
        assertEquals(3, states.last().universeCount)
        assertEquals(3, states.last().evaluatedCount)
        assertEquals(
            setOf("FUND123", "اخزا۱۴۰۶", "FUND"),
            states.last().candidates.map { it.symbol }.toSet(),
        )
    }

    @Test
    fun zeroVolumeQuotesAreExcludedButZeroLiveTurnoverIsResolvedFromHistory() {
        val gateway = FakeHunterGateway()
        val states = mutableListOf<HunterScanUiState>()
        val controller = HunterScanController(gateway, states::add, FakeTimeoutScheduler())
        controller.scan()
        gateway.marketWatchCallback!!(
            ProviderResult.Success(
                listOf(
                    quote(1, 100, volume = 0),
                    quote(2, 0),
                    quote(3, 60_000_000_000L),
                ),
                now,
            ),
        )

        assertEquals(listOf("INS2", "INS3"), gateway.candleRequests.map { it.value })
        assertEquals(3, states.last().universeCount)
    }

    @Test
    fun closedMarketUsesLastTradedDailyBarWhenLatestHistoryRowHasZeroVolume() {
        val gateway = FakeHunterGateway()
        gateway.candleOverride = { id ->
            val history = candles(id)
            val zeroVolumeLast =
                history.last().copy(
                volume = 0L,
                tradedValueRial = BigDecimal.ZERO,
            )
            ProviderResult.Success(history.dropLast(1) + zeroVolumeLast, now)
        }
        val states = mutableListOf<HunterScanUiState>()
        val controller = HunterScanController(gateway, states::add, FakeTimeoutScheduler())
        controller.allowClosedMarket = true
        controller.scan()
        gateway.marketWatchCallback!!(
            ProviderResult.Success(listOf(quote(1, 0L, volume = 0L)), now),
        )

        assertEquals(1, states.last().candidates.size)
        assertEquals(100_000.0, states.last().candidates.single().turnoverRial, 0.0001)
        assertTrue(states.last().closedMarket)
        assertFalse(states.last().loading)
    }

    @Test
    fun emptyMarketWatchRetainsUniverseCountAndDoesNotRequestHistory() {
        val gateway = FakeHunterGateway()
        val states = mutableListOf<HunterScanUiState>()
        val controller = HunterScanController(gateway, states::add, FakeTimeoutScheduler())
        controller.scan()
        gateway.marketWatchCallback!!(ProviderResult.Success(emptyList(), now))

        assertEquals(0, states.last().universeCount)
        assertNotNull(states.last().error)
        assertTrue(gateway.candleRequests.isEmpty())
    }

    @Test
    fun invalidateStopsLoadingAllowsRescanAndIgnoresStaleMarketWatchResponse() {
        val gateway = FakeHunterGateway()
        val states = mutableListOf<HunterScanUiState>()
        val controller = HunterScanController(gateway, states::add, FakeTimeoutScheduler())
        controller.scan()
        val staleCallback = gateway.marketWatchCallback!!        controller.invalidate()

        assertFalse(states.last().loading)
        assertEquals(2, states.size)

        controller.scan()
        assertEquals(2, gateway.marketWatchCalls)
        val stateCountBeforeStaleResponse = states.size
        staleCallback(ProviderResult.Success(emptyList(), now))
        assertEquals(stateCountBeforeStaleResponse, states.size)
        assertTrue(states.last().loading)

        gateway.marketWatchCallback!!(ProviderResult.Success(emptyList(), now))
        assertFalse(states.last().loading)
        assertNotNull(states.last().error)
    }

    @Test
    fun repeatedScanWhileLoadingDoesNotStartAnotherMarketWatchRequest() {
        val gateway = FakeHunterGateway()
        val states = mutableListOf<HunterScanUiState>()
        val controller = HunterScanController(gateway, states::add, FakeTimeoutScheduler())
        controller.scan()
        controller.scan()

        assertEquals(1, gateway.marketWatchCalls)
        assertNull(states.last().error)
    }

    @Test
    fun fewerThanTwentyFiveValidCandlesAreSkippedWithoutFlowRequest() {
        val gateway = FakeHunterGateway()
        gateway.candleOverride = { id -> ProviderResult.Success(candles(id).take(24), now) }
        val states = mutableListOf<HunterScanUiState>()
        val controller = HunterScanController(gateway, states::add, FakeTimeoutScheduler())
        controller.scan()
        gateway.marketWatchCallback!!(ProviderResult.Success(listOf(quote(1, 60_000_000_000L)), now))

        assertTrue(gateway.flowRequests.isEmpty())
        assertEquals(1, states.last().skippedCount)
        assertTrue(states.last().candidates.isEmpty())
    }

    @Test
    fun exactlySixtyFiveCompletedDailyCandlesReachClientFlowStage() {
        val gateway = FakeHunterGateway()
        gateway.candleOverride = { id -> ProviderResult.Success(candles(id).take(65), now) }
        val states = mutableListOf<HunterScanUiState>()
        val controller = HunterScanController(gateway, states::add, FakeTimeoutScheduler())
        controller.scan()
        gateway.marketWatchCallback!!(ProviderResult.Success(listOf(quote(1, 60_000_000_000L)), now))

        assertEquals(1, gateway.flowRequests.size)
        assertEquals(1, states.last().evaluatedCount)
        assertEquals(0, states.last().skippedCount)
        assertFalse(states.last().loading)
    }

    @Test
    fun incompleteCurrentDayCandleDoesNotCountTowardMinimumHistory() {
        val gateway = FakeHunterGateway()
        gateway.candleOverride = { id ->
            val incomplete =
                candles(id).last().copy(
                    openTime = now,
                    closeTime = now.plusSeconds(86_400L),
                )
            ProviderResult.Success(candles(id).take(60) + incomplete, now)
        }
        val states = mutableListOf<HunterScanUiState>()
        val controller = HunterScanController(gateway, states::add, FakeTimeoutScheduler())
        controller.horizon = ir.sarmayehyar.domain.HunterHorizon.POSITIONAL
        controller.scan()
        gateway.marketWatchCallback!!(ProviderResult.Success(listOf(quote(1, 60_000_000_000L)), now))

        assertTrue(gateway.flowRequests.isEmpty())
        assertEquals(1, states.last().skippedCount)
        assertTrue(states.last().candidates.isEmpty())
        assertFalse(states.last().loading)
    }

    @Test
    fun candleHistoryWithForeignInstrumentIsRejectedBeforeClientFlowRequest() {
        val gateway = FakeHunterGateway()
        gateway.candleOverride = { id ->
            val history = candles(id)
            ProviderResult.Success(
                history.dropLast(1) +
                    history.last().copy(
                        instrumentId = InstrumentId("OTHER"),
                    ),
                now,
            )
        }
        val states = mutableListOf<HunterScanUiState>()
        val controller = HunterScanController(gateway, states::add, FakeTimeoutScheduler())
        controller.scan()
        gateway.marketWatchCallback!!(ProviderResult.Success(listOf(quote(1, 60_000_000_000L)), now))

        assertTrue(gateway.flowRequests.isEmpty())
        assertEquals(1, states.last().skippedCount)
        assertTrue(states.last().candidates.isEmpty())
        assertFalse(states.last().loading)
    }

    @Test
    fun duplicateDailyCandleTimesAreRejectedBeforeClientFlowRequest() {
        val gateway = FakeHunterGateway()
        gateway.candleOverride = { id ->
            val history = candles(id)
            ProviderResult.Success(
                history.dropLast(1) +
                    history.last().copy(
                        openTime = history[68].openTime,
                        closeTime = history[68].closeTime,
                    ),
                now,
            )
        }
        val states = mutableListOf<HunterScanUiState>()
        val controller = HunterScanController(gateway, states::add, FakeTimeoutScheduler())
        controller.scan()
        gateway.marketWatchCallback!!(ProviderResult.Success(listOf(quote(1, 60_000_000_000L)), now))

        assertTrue(gateway.flowRequests.isEmpty())
        assertEquals(1, states.last().skippedCount)
        assertTrue(states.last().candidates.isEmpty())
        assertFalse(states.last().loading)
    }

    @Test
    fun overlappingDailyCandlePeriodsAreRejectedBeforeClientFlowRequest() {
        val gateway = FakeHunterGateway()
        gateway.candleOverride = { id ->
            val history = candles(id)
            ProviderResult.Success(
                history.dropLast(1) +
                    history.last().copy(
                        openTime = history[68].closeTime.minusSeconds(3_600L),
                    ),
                now,
            )
        }
        val states = mutableListOf<HunterScanUiState>()
        val controller = HunterScanController(gateway, states::add, FakeTimeoutScheduler())
        controller.scan()
        gateway.marketWatchCallback!!(ProviderResult.Success(listOf(quote(1, 60_000_000_000L)), now))

        assertTrue(gateway.flowRequests.isEmpty())
        assertEquals(1, states.last().skippedCount)
        assertTrue(states.last().candidates.isEmpty())
        assertFalse(states.last().loading)
    }

    @Test
    fun failedCandleRequestSkipsSymbolAndFinishesScan() {
        val gateway = FakeHunterGateway()
        gateway.candleOverride = {
            ProviderResult.Failure(ProviderFailure(ProviderFailureKind.NETWORK, "history offline", now, retryable = true))
        }
        val states = mutableListOf<HunterScanUiState>()
        val controller = HunterScanController(gateway, states::add, FakeTimeoutScheduler())
        controller.scan()
        gateway.marketWatchCallback!!(ProviderResult.Success(listOf(quote(1, 60_000_000_000L)), now))

        assertTrue(gateway.flowRequests.isEmpty())
        assertEquals(1, states.last().skippedCount)
        assertFalse(states.last().loading)
    }

    @Test
    fun unusableZeroClientFlowKeepsSymbolWithNeutralFlowScore() {
        val gateway = FakeHunterGateway()
        gateway.flowOverride =
            ProviderResult.Success(
                listOf(
                    validFlow().copy(
                        naturalBuyVolume = BigDecimal.ZERO, naturalSellVolume = BigDecimal.ZERO,
                        naturalBuyCount = 0, naturalSellCount = 0,
                    ),
                ),
                now,
            )
        val states = mutableListOf<HunterScanUiState>()
        val controller = HunterScanController(gateway, states::add, FakeTimeoutScheduler())
        controller.scan()
        gateway.marketWatchCallback!!(ProviderResult.Success(listOf(quote(1, 60_000_000_000L)), now))
        assertEquals(1, states.last().evaluatedCount)
        assertTrue(states.last().candidates.isNotEmpty())
        assertEquals(50.0, states.last().candidates.first().breakdown.flow, 0.0001)
    }

    @Test
    fun emptyClientFlowHistoryKeepsSymbolWithNeutralFlowScore() {
        val gateway = FakeHunterGateway()
        gateway.flowOverride = ProviderResult.Success(emptyList(), now)
        val states = mutableListOf<HunterScanUiState>()
        val controller = HunterScanController(gateway, states::add, FakeTimeoutScheduler())
        controller.scan()
        gateway.marketWatchCallback!!(ProviderResult.Success(listOf(quote(1, 60_000_000_000L)), now))
        assertTrue(states.last().candidates.isNotEmpty())
        assertEquals(1, states.last().evaluatedCount)
        assertEquals(0, states.last().skippedCount)
        assertFalse(states.last().loading)
    }

    @Test
    fun latestEligibleClientFlowDayPassesActualNaturalTradeValuesIntoHunter() {
        val gateway = FakeHunterGateway()
        gateway.flowOverride =
            ProviderResult.Success(
                listOf(
                    validFlow(LocalDate.parse("2026-12-22")).copy(
                        naturalBuyValue = BigDecimal("900000"),
                        naturalSellValue = BigDecimal("100000"),
                    ),
                    validFlow(LocalDate.parse("2026-12-24")).copy(
                        naturalBuyValue = BigDecimal("9000000"),
                        naturalSellValue = BigDecimal.ZERO,
                    ),
                    validFlow(LocalDate.parse("2026-12-23")).copy(
                        naturalBuyValue = BigDecimal("400000"),
                        naturalSellValue = BigDecimal("150000"),
                    ),
                ),
                now,
            )
        val states = mutableListOf<HunterScanUiState>()
        val controller = HunterScanController(gateway, states::add, FakeTimeoutScheduler())

        controller.scan()
        gateway.marketWatchCallback!!(
            ProviderResult.Success(
                listOf(quote(1, 60_000_000_000L)),
                now,
            ),
        )

        val candidate = states.last().candidates.single()
        assertEquals(250_000.0, candidate.netIndividualMoneyRial, 0.0001)
        assertEquals(1, states.last().evaluatedCount)
        assertEquals(0, states.last().skippedCount)
    }

    @Test
    fun clientFlowVolumeOverflowKeepsSymbolWithNeutralFlowScore() {
        val gateway = FakeHunterGateway()
        gateway.flowOverride = ProviderResult.Success(listOf(validFlow().copy(naturalBuyVolume = BigDecimal("9223372036854775808"))), now)
        val states = mutableListOf<HunterScanUiState>()
        val controller = HunterScanController(gateway, states::add, FakeTimeoutScheduler())
        controller.scan()
        gateway.marketWatchCallback!!(ProviderResult.Success(listOf(quote(1, 60_000_000_000L)), now))
        assertTrue(states.last().candidates.isNotEmpty())
        assertEquals(1, states.last().evaluatedCount)
        assertEquals(0, states.last().skippedCount)
        assertEquals(50.0, states.last().candidates.first().breakdown.flow, 0.0001)
        assertFalse(states.last().loading)
    }

    @Test
    fun clientFlowParticipantCountOverflowKeepsSymbolWithNeutralFlowScore() {
        val gateway = FakeHunterGateway()
        gateway.flowOverride = ProviderResult.Success(listOf(validFlow().copy(naturalBuyCount = Int.MAX_VALUE.toLong() + 1L)), now)
        val states = mutableListOf<HunterScanUiState>()
        val controller = HunterScanController(gateway, states::add, FakeTimeoutScheduler())
        controller.scan()
        gateway.marketWatchCallback!!(ProviderResult.Success(listOf(quote(1, 60_000_000_000L)), now))
        assertTrue(states.last().candidates.isNotEmpty())
        assertEquals(1, states.last().evaluatedCount)
        assertEquals(0, states.last().skippedCount)
        assertEquals(50.0, states.last().candidates.first().breakdown.flow, 0.0001)
        assertFalse(states.last().loading)
    }

    @Test
    fun failedClientFlowRequestKeepsSymbolWithNeutralFlowScore() {
        val gateway = FakeHunterGateway()
        gateway.flowOverride = ProviderResult.Failure(ProviderFailure(ProviderFailureKind.NETWORK, "flow offline", now, retryable = true))
        val states = mutableListOf<HunterScanUiState>()
        val controller = HunterScanController(gateway, states::add, FakeTimeoutScheduler())
        controller.scan()
        gateway.marketWatchCallback!!(ProviderResult.Success(listOf(quote(1, 60_000_000_000L)), now))
        assertTrue(states.last().candidates.isNotEmpty())
        assertEquals(1, states.last().evaluatedCount)
        assertEquals(0, states.last().skippedCount)
        assertEquals(50.0, states.last().candidates.first().breakdown.flow, 0.0001)
        assertFalse(states.last().loading)
    }

    @Test
    fun staleClientFlowHistoryDoesNotBlockNeutralFlowScoring() {
        val gateway = FakeHunterGateway()
        gateway.flowOverride = ProviderResult.Success(listOf(validFlow(LocalDate.parse("2026-12-01"))), now)
        val states = mutableListOf<HunterScanUiState>()
        val controller = HunterScanController(gateway, states::add, FakeTimeoutScheduler())
        controller.scan()
        gateway.marketWatchCallback!!(ProviderResult.Success(listOf(quote(1, 60_000_000_000L)), now))
        assertTrue(states.last().candidates.isNotEmpty())
        assertEquals(1, states.last().evaluatedCount)
        assertEquals(0, states.last().skippedCount)