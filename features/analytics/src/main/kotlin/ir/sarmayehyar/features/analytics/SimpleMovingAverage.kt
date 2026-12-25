package ir.sarmayehyar.features.analytics
import java.math.BigDecimal
import java.math.MathContext
object SimpleMovingAverage {
 fun calculate(values:List<BigDecimal>,period:Int):List<BigDecimal?> {
  require(period>0)
  return values.indices.map { i ->
   if(i+1<period) null else values.subList(i+1-period,i+1).fold(BigDecimal.ZERO,BigDecimal::add).divide(BigDecimal(period),MathContext.DECIMAL128)
  }
 }
}
