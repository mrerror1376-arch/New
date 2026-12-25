package ir.sarmayehyar.features.markets
import java.math.BigDecimal
import java.time.Duration
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
class QuoteFreshnessTest {
 @Test fun classifiesFreshStaleAndFuture(){
  val now=Instant.parse("2026-01-01T10:00:00Z")
  fun q(event:Instant)=QuoteObservation("GOLD",BigDecimal("100"),"IRR/g","test",event,now,QuoteQuality.VALID)
  assertEquals(QuoteQuality.VALID,QuoteFreshness.classify(q(now.minusSeconds(30)),now,Duration.ofMinutes(1)))
  assertEquals(QuoteQuality.STALE,QuoteFreshness.classify(q(now.minusSeconds(90)),now,Duration.ofMinutes(1)))
  assertEquals(QuoteQuality.INVALID,QuoteFreshness.classify(q(now.plusSeconds(1)),now,Duration.ofMinutes(1)))
 }
}
