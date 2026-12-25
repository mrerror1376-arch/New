package ir.sarmayehyar.features.alerts
import java.math.BigDecimal
import java.time.Instant
enum class AlertDirection { ABOVE, BELOW }
data class AlertPriceInput(val instrumentId:String,val price:BigDecimal?,val observedAt:Instant,val isFresh:Boolean)
data class PriceAlert(val id:String,val instrumentId:String,val threshold:BigDecimal,val direction:AlertDirection) {
 init { require(id.isNotBlank() && instrumentId.isNotBlank()); require(threshold>=BigDecimal.ZERO) }
 fun evaluate(input:AlertPriceInput):Boolean {
  if(!input.isFresh || input.price==null || input.instrumentId!=instrumentId) return false
  return when(direction) { AlertDirection.ABOVE -> input.price>=threshold; AlertDirection.BELOW -> input.price<=threshold }
 }
}
