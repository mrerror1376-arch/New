package ir.sarmayehyar.app

import ir.sarmayehyar.data.provider.ClientTypeDailyActivity
import ir.sarmayehyar.data.provider.InstrumentDetails
import ir.sarmayehyar.data.provider.MarketWatchQuery
import ir.sarmayehyar.data.provider.MarketWatchQuote
import ir.sarmayehyar.data.provider.ProviderFailure
import ir.sarmayehyar.data.provider.ProviderFailureKind
import ir.sarmayehyar.data.provider.ProviderResult
import ir.sarmayehyar.domain.CandleInterval
import ir.sarmayehyar.domain.HunterFlow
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
        assertEquals(HunterFlowSource.CURRENT_CLIENT_TYPE_SNAPSHOT, provenance.clientFlowSource)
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
    fun priorSessionClientFlowIsNotPairedWithLiveMarketWatchPrice() {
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

        val candidate = states.last().candidates.single()
        val provenance = candidate.provenance!!
        assertNull(provenance.clientFlowTradingDate)
        assertEquals(HunterFlowSource.UNAVAILABLE, provenance.clientFlowSource)
        assertEquals(HunterFlowValueBasis.UNAVAILABLE, provenance.clientFlowValueBasis)
        assertEquals(50.0, candidate.breakdown.flow, 0.0001)
    }

    @Test
    fun technicalStageRejectsUnqualifiedSymbolsBeforeRequestingClientFlow() {
        val gateway = FakeHunterGateway()
        val states = mutableListOf<HunterScanUiState>()
        val controller = HunterScanController(gateway, states::add, FakeTimeoutScheduler())
        controller.mode = ir.sarmayehyar.domain.HunterMode.NEAR_RESISTANCE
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
        val controller = HunterScanController(gateway, states::add, FakeTimeoutScheduler())
        controller.scan()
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
            ProviderResult.Success(listOf(quote(1, 0L, volume = 0L).copy(eventDate = 20261222)), now),
        )

        assertEquals(1, states.last().candidates.size)
        assertEquals(100_000.0, states.last().candidates.single().turnoverRial, 0.0001)
        assertTrue(states.last().closedMarket)
        assertFalse(states.last().loading)
    }

    @Test
    fun sameDayZeroVolumeDoesNotAssumeMarketIsClosedOrUseHistoricalPrice() {
        val gateway = FakeHunterGateway()
        val states = mutableListOf<HunterScanUiState>()
        val controller = HunterScanController(gateway, states::add, FakeTimeoutScheduler())
        controller.allowClosedMarket = true
        controller.scan()
        gateway.marketWatchCallback!!(
            ProviderResult.Success(listOf(quote(1, 0L, volume = 0L).copy(eventDate = 20261223)), now),
        )

        assertFalse(states.last().closedMarket)
        assertTrue(gateway.candleRequests.isEmpty())
        assertNotNull(states.last().error)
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
        val staleCallback = gateway.marketWatchCallback!!
        controller.invalidate()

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
    fun onlySameSessionClientFlowPassesActualNaturalTradeValuesIntoHunter() {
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
        assertEquals(50.0, states.last().candidates.first().breakdown.flow, 0.0001)
        assertFalse(states.last().loading)
    }

    @Test
    fun futureClientFlowHistoryDoesNotBlockNeutralFlowScoring() {
        val gateway = FakeHunterGateway()
        gateway.flowOverride = ProviderResult.Success(listOf(validFlow(LocalDate.parse("2026-12-24"))), now)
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
    fun lateCandleResponseAfterInvalidateCannotStartClientFlowRequest() {
        val gateway = FakeHunterGateway()
        gateway.deferCandles = true
        val states = mutableListOf<HunterScanUiState>()
        val controller = HunterScanController(gateway, states::add, FakeTimeoutScheduler())
        controller.scan()
        gateway.marketWatchCallback!!(ProviderResult.Success(listOf(quote(1, 60_000_000_000L)), now))
        val stateCount = states.size

        controller.invalidate()
        assertEquals(stateCount + 1, states.size)
        assertFalse(states.last().loading)

        gateway.pendingCandleCallbacks.single()(ProviderResult.Success(candles(InstrumentId("INS1")), now))

        assertEquals(stateCount + 1, states.size)
        assertTrue(gateway.flowRequests.isEmpty())
    }

    @Test
    fun disposePreventsLateMarketWatchResponseAndFutureScans() {
        val gateway = FakeHunterGateway()
        val states = mutableListOf<HunterScanUiState>()
        val controller = HunterScanController(gateway, states::add, FakeTimeoutScheduler())
        controller.scan()
        val stateCount = states.size

        controller.dispose()
        gateway.marketWatchCallback!!(ProviderResult.Success(emptyList(), now))
        controller.scan()

        assertEquals(stateCount, states.size)
        assertEquals(1, gateway.marketWatchCalls)
    }

    @Test
    fun disposePreventsLateClientFlowResponseFromPublishing() {
        val gateway = FakeHunterGateway()
        gateway.deferFlow = true
        val states = mutableListOf<HunterScanUiState>()
        val controller = HunterScanController(gateway, states::add, FakeTimeoutScheduler())
        controller.scan()
        gateway.marketWatchCallback!!(ProviderResult.Success(listOf(quote(1, 60_000_000_000L)), now))
        assertEquals(1, gateway.flowRequests.size)
        val stateCount = states.size

        controller.dispose()
        gateway.pendingFlowCallbacks.single()(ProviderResult.Success(listOf(validFlow()), now))

        assertEquals(stateCount, states.size)
    }

    @Test
    fun marketWatchTimeoutEndsLoadingAndIgnoresLateResponse() {
        val gateway = FakeHunterGateway()
        val scheduler = FakeTimeoutScheduler()
        val states = mutableListOf<HunterScanUiState>()
        val controller = HunterScanController(gateway, states::add, scheduler)
        controller.scan()
        scheduler.runNext()
        assertFalse(states.last().loading)
        assertEquals("مهلت دریافت اطلاعات بازار به پایان رسید", states.last().error)
        val stateCount = states.size
        gateway.marketWatchCallback!!(ProviderResult.Success(emptyList(), now))
        assertEquals(stateCount, states.size)
    }

    @Test
    fun candleTimeoutSkipsSymbolAndContinuesShortlist() {
        val gateway = FakeHunterGateway().apply { deferCandles = true }
        val scheduler = FakeTimeoutScheduler()
        val states = mutableListOf<HunterScanUiState>()
        val controller = HunterScanController(gateway, states::add, scheduler)
        controller.scan()
        gateway.marketWatchCallback!!(
            ProviderResult.Success(
                listOf(quote(1, 120_000_000_000L), quote(2, 60_000_000_000L)),
                now,
            ),
        )
        assertEquals(1, gateway.candleRequests.size)
        scheduler.runNext()
        assertEquals(2, gateway.candleRequests.size)
        assertEquals(0, gateway.flowRequests.size)
        assertTrue(states.last().loading)
        gateway.pendingCandleCallbacks.last()(ProviderResult.Success(candles(InstrumentId("INS2")), now))
        gateway.pendingCandleCallbacks.first()(ProviderResult.Success(candles(InstrumentId("INS1")), now))
        assertFalse(states.last().loading)
        assertEquals(1, states.last().skippedCount)
    }

    @Test
    fun clientFlowTimeoutKeepsSymbolWithNeutralFlowScore() {
        val gateway = FakeHunterGateway().apply { deferFlow = true }
        val scheduler = FakeTimeoutScheduler()
        val states = mutableListOf<HunterScanUiState>()
        val controller = HunterScanController(gateway, states::add, scheduler)
        controller.scan()
        gateway.marketWatchCallback!!(ProviderResult.Success(listOf(quote(1, 60_000_000_000L)), now))
        scheduler.runNext()
        assertTrue(states.last().candidates.isNotEmpty())
        assertEquals(0, states.last().skippedCount)
        assertEquals(50.0, states.last().candidates.first().breakdown.flow, 0.0001)
        gateway.pendingFlowCallbacks.single()(ProviderResult.Success(listOf(validFlow()), now))
        assertEquals(1, states.last().evaluatedCount)
    }

    @Test
    fun marketWatchCallbackAndTimeoutRaceCompletesRequestOnlyOnce() {
        val gateway = FakeHunterGateway()
        val states = mutableListOf<HunterScanUiState>()
        val scheduler = FakeTimeoutScheduler()
        val controller = HunterScanController(gateway, states::add, scheduler)
        controller.scan()
        val callback = gateway.marketWatchCallback!!
        val start = CountDownLatch(1)
        val callbackThread =
            Thread {
                start.await()
                callback(ProviderResult.Success(emptyList(), now))
            }
        val timeoutThread =
            Thread {
                start.await()
                scheduler.runNext()
            }

        callbackThread.start()
        timeoutThread.start()
        start.countDown()
        callbackThread.join()
        timeoutThread.join()

        assertEquals(2, states.size)
        assertFalse(states.last().loading)
        assertTrue(
            states.last().error == "مهلت دریافت اطلاعات بازار به پایان رسید" ||
                states.last().error == "در گروه انتخاب‌شده نماد دارای معامله و ارزش معاملات معتبر پیدا نشد",
        )
        assertTrue(gateway.candleRequests.isEmpty())
    }

    @Test
    fun repeatedMarketWatchCallbackCannotRestartOrOverwriteCompletedScan() {
        val gateway = FakeHunterGateway()
        val states = mutableListOf<HunterScanUiState>()
        val controller = HunterScanController(gateway, states::add, FakeTimeoutScheduler())
        controller.scan()
        val callback = gateway.marketWatchCallback!!
        callback(ProviderResult.Success(emptyList(), now))
        val completed = states.last()

        callback(ProviderResult.Success(listOf(quote(1, 60_000_000_000L)), now))

        assertEquals(completed, states.last())
        assertTrue(gateway.candleRequests.isEmpty())
        assertEquals(1, gateway.marketWatchCalls)
    }

    @Test
    fun intradayIntervalsAreRequestedOnceAndReportedIndependently() {
        val gateway = FakeHunterGateway()
        val instrument = InstrumentId("INS1")
        gateway.intradayOverride =
            ProviderResult.Success(
                mapOf(
                    CandleInterval.FIVE_MINUTES to
                        intradayCandles(
                            instrument, CandleInterval.FIVE_MINUTES, listOf("2026-12-23"), 20,
                        ),
                    CandleInterval.ONE_HOUR to
                        intradayCandles(
                            instrument, CandleInterval.ONE_HOUR, listOf("2026-12-22", "2026-12-23"), 4,
                        ),
                    CandleInterval.THREE_HOURS to
                        intradayCandles(
                            instrument, CandleInterval.THREE_HOURS,
                            listOf("2026-12-21", "2026-12-22", "2026-12-23"), 2,
                        ),
                ),
                now,
            )
        val states = mutableListOf<HunterScanUiState>()
        val controller = HunterScanController(gateway, states::add, FakeTimeoutScheduler())
        controller.scan()
        gateway.marketWatchCallback!!(ProviderResult.Success(listOf(quote(1, 60_000_000_000L)), now))

        assertEquals(listOf(instrument), gateway.intradayRequests)
        val summary = states.last().intradayByInstrument.getValue("INS1")
        assertTrue(summary.getValue(CandleInterval.FIVE_MINUTES).sufficientHistory)
        assertTrue(summary.getValue(CandleInterval.ONE_HOUR).sufficientHistory)
        assertTrue(summary.getValue(CandleInterval.THREE_HOURS).sufficientHistory)
        assertNotNull(summary.getValue(CandleInterval.FIVE_MINUTES).rsi14)
        assertNull(summary.getValue(CandleInterval.ONE_HOUR).rsi14)
        assertNull(summary.getValue(CandleInterval.THREE_HOURS).ema20)
        assertEquals(1, states.last().candidates.size)
        assertFalse(states.last().loading)
    }

    @Test
    fun intradayBarsAfterProviderReceiptAreExcludedFromAnalysis() {
        val gateway = FakeHunterGateway()
        val instrument = InstrumentId("INS1")
        val receivedAt = now.minusSeconds(9_000)
        gateway.intradayOverride =
            ProviderResult.Success(
                mapOf(
                    CandleInterval.FIVE_MINUTES to
                        intradayCandles(
                            instrument,
                            CandleInterval.FIVE_MINUTES,
                            listOf("2026-12-23"),
                            20,
                        ),
                ),
                receivedAt,
            )
        val states = mutableListOf<HunterScanUiState>()
        val controller = HunterScanController(gateway, states::add, FakeTimeoutScheduler())
        controller.scan()
        gateway.marketWatchCallback!!(
            ProviderResult.Success(listOf(quote(1, 60_000_000_000L)), now),
        )

        val summary =
            states.last().intradayByInstrument.getValue("INS1")
                .getValue(CandleInterval.FIVE_MINUTES)
        assertTrue(summary.sufficientHistory)
        assertEquals(12, summary.candleCount)
        assertNull(summary.rsi14)
        assertEquals(1, states.last().candidates.size)
        assertFalse(states.last().loading)
    }

    @Test
    fun intradayTimeoutKeepsDailyCandidateAndMarksEachResolutionUnavailable() {
        val gateway = FakeHunterGateway().apply { deferIntraday = true }
        val scheduler = FakeTimeoutScheduler()
        val states = mutableListOf<HunterScanUiState>()
        val controller = HunterScanController(gateway, states::add, scheduler)
        controller.scan()
        gateway.marketWatchCallback!!(ProviderResult.Success(listOf(quote(1, 60_000_000_000L)), now))
        assertEquals(1, gateway.intradayRequests.size)
        assertEquals(95_000L, scheduler.scheduledDelays.last())

        scheduler.runNext()

        assertFalse(states.last().loading)
        assertEquals(1, states.last().candidates.size)
        val summaries = states.last().intradayByInstrument.getValue("INS1")
        assertTrue(summaries.values.all { !it.sufficientHistory })
        assertTrue(summaries.values.all { it.message?.contains("مهلت") == true })
        gateway.pendingIntradayCallbacks.single()(ProviderResult.Success(emptyMap(), now))
        assertEquals(1, states.last().candidates.size)
        assertTrue(states.last().intradayByInstrument.getValue("INS1").values.all { !it.sufficientHistory })
    }

    @Test
    fun intradayTopTwentyIsChosenAfterAllFlowCallbacksRegardlessOfCompletionOrder() {
        val gateway =
            FakeHunterGateway().apply {
                deferCandles = true
                deferFlow = true
            }
        val states = mutableListOf<HunterScanUiState>()
        val controller = HunterScanController(gateway, states::add, FakeTimeoutScheduler())
        controller.parallelism = 21
        controller.scan()

        val quotes =
            (1..21).map { number ->
                // INS1 has negligible but positive turnover; it must remain eligible.
                quote(
                    number,
                    if (number == 1) 1L else number.toLong() * 1_000_000L,
                    volume = number.toLong() * 1_000L,
                )
            }
        gateway.marketWatchCallback!!(ProviderResult.Success(quotes, now))
        assertEquals(21, gateway.candleRequests.size)

        gateway.pendingCandleCallbacks.toList().forEachIndexed { index, callback ->
            callback(
                ProviderResult.Success(
                    candles(gateway.candleRequests[index]),
                    now,
                ),
            )
        }
        assertEquals(21, gateway.pendingFlowCallbacks.size)

        // Complete flow requests in reverse order. INS21 has weak flow;
        // every other symbol has stronger natural-person net buying.
        gateway.pendingFlowCallbacks.indices.reversed().forEach { index ->
            val instrument = gateway.flowRequests[index]
            val activity =
                if (instrument.value == "INS21") {
                    validFlow().copy(
                        naturalBuyVolume = BigDecimal("500"),
                        naturalSellVolume = BigDecimal("2000"),
                        naturalBuyValue = BigDecimal("50000"),
                        naturalSellValue = BigDecimal("200000"),
                    )
                } else {
                    validFlow().copy(
                        naturalBuyVolume = BigDecimal("2000"),
                        naturalSellVolume = BigDecimal("1000"),
                        naturalBuyValue = BigDecimal("200000"),
                        naturalSellValue = BigDecimal("100000"),
                    )
                }
            gateway.pendingFlowCallbacks[index](
                ProviderResult.Success(listOf(activity), now),
            )
        }

        assertEquals(20, gateway.intradayRequests.size)
        assertFalse(gateway.intradayRequests.any { it.value == "INS21" })
        assertTrue(gateway.intradayRequests.any { it.value == "INS1" })
        assertEquals(21, states.last().evaluatedCount)
        assertFalse(states.last().loading)
    }

    private fun intradayCandles(
        instrumentId: InstrumentId,
        interval: CandleInterval,
        dates: List<String>,
        barsPerSession: Int,
    ): List<MarketCandle> {
        val minutes =
            when (interval) {
                CandleInterval.FIVE_MINUTES -> 5L
                CandleInterval.ONE_HOUR -> 60L
                CandleInterval.THREE_HOURS -> 180L
                else -> error("Unsupported test interval")
            }
        val zone = java.time.ZoneId.of("Asia/Tehran")
        return dates.flatMap { rawDate ->
            val date = LocalDate.parse(rawDate)
            (0 until barsPerSession).map { index ->
                val open = date.atTime(9, 0).atZone(zone).toInstant().plusSeconds(index * minutes * 60L)
                val close = open.plusSeconds(minutes * 60L)
                val price = BigDecimal.valueOf(100L + index)
                MarketCandle(
                    instrumentId, interval, open, close,
                    price, price.add(BigDecimal.ONE), price.subtract(BigDecimal.ONE),
                    price, 1_000L, "test",
                )
            }
        }
    }

    private class FakeTimeoutScheduler : HunterScanTimeoutScheduler {
        private data class Pending(val task: () -> Unit, var cancelled: Boolean = false)

        private val pending = mutableListOf<Pending>()
        val scheduledDelays = mutableListOf<Long>()

        override fun schedule(
            delayMillis: Long,
            task: () -> Unit,
        ): HunterScanCancellation {
            assertTrue(delayMillis > 0L)
            scheduledDelays += delayMillis
            val entry = Pending(task)
            pending += entry
            return HunterScanCancellation { entry.cancelled = true }
        }

        fun runNext() {
            val entry = pending.firstOrNull { !it.cancelled } ?: error("No active timeout was scheduled")
            entry.cancelled = true
            entry.task()
        }
    }

    private fun validFlow(date: LocalDate = LocalDate.parse("2026-12-23")) =
        ClientTypeDailyActivity(
            tradingDate = date,
            naturalBuyVolume = BigDecimal("1000"), legalBuyVolume = BigDecimal.ZERO,
            naturalSellVolume = BigDecimal("500"), legalSellVolume = BigDecimal.ZERO,
            naturalBuyValue = BigDecimal("100000"), legalBuyValue = BigDecimal.ZERO,
            naturalSellValue = BigDecimal("50000"), legalSellValue = BigDecimal.ZERO,
            naturalBuyCount = 10, legalBuyCount = 0, naturalSellCount = 10, legalSellCount = 0,
        )

    private fun instrumentDetails(
        instrumentId: InstrumentId,
        sectorName: String,
    ) = InstrumentDetails(
        instrumentId = instrumentId,
        symbol = "SYM",
        fullName = "Test symbol",
        isin = null,
        marketTitle = null,
        marketFlow = null,
        totalShares = null,
        baseVolume = null,
        eps = null,
        sectorPe = null,
        priceToSales = null,
        sectorName = sectorName,
        minimumPriceLimit = null,
        maximumPriceLimit = null,
        dataDate = null,
    )

    private fun quote(
        number: Int,
        value: Long,
        volume: Long = 1_000L,
    ) = MarketWatchQuote(
        instrumentId = InstrumentId("INS$number"),
        symbol = "SYM" + ('A' + number),
        fullName = "Symbol $number",
        marketFlow = null,
        lastTradePrice = null,
        closingPrice = null,
        previousClose = null,
        firstPrice = null,
        minimumPrice = null,
        maximumPrice = null,
        tradedVolume = BigDecimal.valueOf(volume),
        tradedValueRial = BigDecimal.valueOf(value),
        tradeCount = null,
        baseVolume = null,
        eventDate = 20261223,
        eventTime = 123045,
        receivedAt = now,
        instrumentTypeCode = 300,
    )

    private inner class FakeHunterGateway : HunterScanGateway {
        var marketWatchCalls = 0
        var marketWatchCallback: ((ProviderResult<List<MarketWatchQuote>>) -> Unit)? = null
        val candleRequests = mutableListOf<InstrumentId>()
        val flowRequests = mutableListOf<InstrumentId>()
        var deferCandles = false
        val pendingCandleCallbacks = mutableListOf<(ProviderResult<List<MarketCandle>>) -> Unit>()
        var deferFlow = false
        val pendingFlowCallbacks = mutableListOf<(ProviderResult<List<ClientTypeDailyActivity>>) -> Unit>()
        var candleOverride: ((InstrumentId) -> ProviderResult<List<MarketCandle>>)? = null
        var flowOverride: ProviderResult<List<ClientTypeDailyActivity>>? = null
        var throwMarketWatch = false
        var throwCandles = false
        var throwFlow = false
        val intradayRequests = mutableListOf<InstrumentId>()
        val detailsRequests = mutableListOf<InstrumentId>()
        var detailsOverride: ((InstrumentId) -> ProviderResult<InstrumentDetails>)? = null
        var tradingAssessmentOverride: ((InstrumentId) -> ProviderResult<InstrumentTradingAssessment>)? = null
        var intradayOverride: ProviderResult<Map<CandleInterval, List<MarketCandle>>>? = null
        var deferIntraday = false
        val pendingIntradayCallbacks = mutableListOf<(ProviderResult<Map<CandleInterval, List<MarketCandle>>>) -> Unit>()

        override fun fetchInstrumentDetails(
            instrumentId: InstrumentId,
            callback: (ProviderResult<InstrumentDetails>) -> Unit,
        ) {
            detailsRequests += instrumentId
            callback(
                detailsOverride?.invoke(instrumentId)
                    ?: ProviderResult.Failure(
                        ProviderFailure(ProviderFailureKind.NOT_FOUND, "details unavailable", now, false),
                    ),
            )
        }

        override fun fetchMarketWatch(
            query: MarketWatchQuery,
            callback: (ProviderResult<List<MarketWatchQuote>>) -> Unit,
        ) {
            marketWatchCalls++
            if (throwMarketWatch) throw IllegalStateException("market watch unavailable")
            marketWatchCallback = callback
        }

        override fun fetchDailyCandles(
            instrumentId: InstrumentId,
            from: Instant,
            until: Instant,
            callback: (ProviderResult<List<MarketCandle>>) -> Unit,
        ) {
            candleRequests += instrumentId
            if (throwCandles) throw IllegalStateException("candle service unavailable")
            if (deferCandles) {
                pendingCandleCallbacks += callback
            } else {
                callback(candleOverride?.invoke(instrumentId) ?: ProviderResult.Success(candles(instrumentId), now))
            }
        }

        override fun fetchTradingAssessment(
            instrumentId: InstrumentId,
            callback: (ProviderResult<InstrumentTradingAssessment>) -> Unit,
        ) {
            callback(
                tradingAssessmentOverride?.invoke(instrumentId)
                    ?: ProviderResult.Failure(
                        ProviderFailure(ProviderFailureKind.PROVIDER_UNAVAILABLE, "status unavailable", now, false),
                    ),
            )
        }

        override fun fetchClientTypeHistory(
            instrumentId: InstrumentId,
            fromDate: LocalDate,
            throughDate: LocalDate,
            callback: (ProviderResult<List<ClientTypeDailyActivity>>) -> Unit,
        ) {
            flowRequests += instrumentId
            if (throwFlow) throw IllegalStateException("client flow unavailable")
            if (deferFlow) {
                pendingFlowCallbacks += callback
            } else {
                callback(flowOverride ?: ProviderResult.Success(listOf(validFlow()), now))
            }
        }

        override fun fetchCurrentClientFlow(
            quote: MarketWatchQuote,
            callback: (ProviderResult<HunterFlow>) -> Unit,
        ) {
            val date =
                quote.eventDate?.let { value ->
                    runCatching {
                        LocalDate.of(
                            value / 10_000,
                            (value / 100) % 100,
                            value % 100,
                        )
                    }.getOrNull()
                }
            if (date == null) {
                callback(ProviderResult.Failure(ProviderFailure(ProviderFailureKind.INVALID_PAYLOAD, "invalid quote date", now, false)))
                return
            }
            fetchClientTypeHistory(quote.instrumentId, date, date) { result ->
                when (result) {
                    is ProviderResult.Failure -> callback(ProviderResult.Failure(result.error))
                    is ProviderResult.Success -> {
                        val row = result.value.singleOrNull { it.tradingDate == date }
                        val flow =
                            try {
                                row?.let {
                                    HunterFlow(
                                        individualBuyVolume = it.naturalBuyVolume.longValueExact(),
                                        individualSellVolume = it.naturalSellVolume.longValueExact(),
                                        individualBuyCount = it.naturalBuyCount.toInt(),
                                        individualSellCount = it.naturalSellCount.toInt(),
                                        individualBuyValueRial = it.naturalBuyValue,
                                        individualSellValueRial = it.naturalSellValue,
                                        tradingDate = it.tradingDate,
                                        source = HunterFlowSource.CURRENT_CLIENT_TYPE_SNAPSHOT,
                                        valueBasis = HunterFlowValueBasis.PROVIDER_REPORTED,
                                    )
                                } ?: HunterFlow(0L, 0L, 0, 0)
                            } catch (_: ArithmeticException) {
                                HunterFlow(0L, 0L, 0, 0)
                            }
                        callback(ProviderResult.Success(flow, result.receivedAt))
                    }
                }
            }
        }

        override fun fetchIntradayIntervals(
            instrumentId: InstrumentId,
            from: Instant,
            until: Instant,
            intervals: Set<CandleInterval>,
            callback: (ProviderResult<Map<CandleInterval, List<MarketCandle>>>) -> Unit,
        ) {
            intradayRequests += instrumentId
            if (deferIntraday) {
                pendingIntradayCallbacks += callback
            } else {
                callback(
                    intradayOverride ?: ProviderResult.Failure(
                        ProviderFailure(ProviderFailureKind.PROVIDER_UNAVAILABLE, "intraday unavailable", now, false),
                    ),
                )
            }
        }
    }

    private fun candles(instrumentId: InstrumentId): List<MarketCandle> =
        (0 until 130).map { index ->
            val closeTime = now.minusSeconds((129L - index) * 86_400L)
            MarketCandle(
                instrumentId = instrumentId,
                interval = CandleInterval.ONE_DAY,
                openTime = closeTime.minusSeconds(1),
                closeTime = closeTime,
                open = BigDecimal("100"),
                high = BigDecimal("101"),
                low = BigDecimal("99"),
                close = BigDecimal("100"),
                volume = 1_000L,
                source = "test",
            )
        }

    @Test
    fun symbolsContainingDigitsRemainInTheFullMarketUniverse() {
        val gateway = FakeHunterGateway()
        val states = mutableListOf<HunterScanUiState>()
        val controller = HunterScanController(gateway, states::add, FakeTimeoutScheduler())
        val digitSymbol = quote(1, 60_000_000_000L).copy(symbol = "خودرو2")

        controller.scan()
        gateway.marketWatchCallback!!(ProviderResult.Success(listOf(digitSymbol), now))

        assertEquals(1, states.last().universeCount)
        assertEquals(1, states.last().evaluatedCount)
        assertEquals("خودرو2", states.last().candidates.single().symbol)
    }

    @Test
    fun eachHorizonScansWithItsConfiguredMinimumHistory() {
        val cases =
            listOf(
                ir.sarmayehyar.domain.HunterHorizon.SHORT to 15,
                ir.sarmayehyar.domain.HunterHorizon.SWING to 30,
                ir.sarmayehyar.domain.HunterHorizon.POSITIONAL to 61,
            )
        cases.forEach { (horizon, requiredCandles) ->
            val gateway = FakeHunterGateway()
            gateway.candleOverride = { id ->
                ProviderResult.Success(candles(id).take(requiredCandles), now)
            }
            val states = mutableListOf<HunterScanUiState>()
            val controller = HunterScanController(gateway, states::add, FakeTimeoutScheduler())
            controller.horizon = horizon
            controller.scan()
            gateway.marketWatchCallback!!(
                ProviderResult.Success(listOf(quote(1, 60_000_000_000L)), now),
            )
            assertEquals(1, gateway.flowRequests.size)
            assertEquals(1, states.last().evaluatedCount)
            assertEquals(0, states.last().skippedCount)
            assertEquals(1, states.last().fundamentalSymbols.size)
        }
    }
}
