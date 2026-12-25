package ir.sarmayehyar.features.analytics
import java.math.BigDecimal
import kotlin.test.Test
import kotlin.test.assertEquals
class SimpleMovingAverageTest {
 @Test fun waitsForFullWindow(){
  val result=SimpleMovingAverage.calculate(listOf("1","2","3","4").map(::BigDecimal),3)
  assertEquals(listOf(null,null,BigDecimal("2"),BigDecimal("3")),result)
 }
}
