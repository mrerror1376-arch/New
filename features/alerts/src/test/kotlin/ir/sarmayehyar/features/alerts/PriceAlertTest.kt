package ir.sarmayehyar.features.alerts
import java.math.BigDecimal
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue
class PriceAlertTest {
 @Test fun suppressesStaleAndUnrelatedPrices(){
  val a=PriceAlert("a1","FOLD",BigDecimal("120"),AlertDirection.ABOVE); val t=Instant.parse("2026-01-01T10:00:00Z")
  assertFalse(a.evaluate(AlertPriceInput("FOLD",BigDecimal("130"),t,false)))
  assertFalse(a.evaluate(AlertPriceInput("FMLI",BigDecimal("130"),t,true)))
  assertTrue(a.evaluate(AlertPriceInput("FOLD",BigDecimal("120"),t,true)))
 }
}
