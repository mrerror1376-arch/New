package ir.sarmayehyar.features.markets
import java.math.BigDecimal
import java.time.Duration
import java.time.Instant
enum class QuoteQuality { VALID, MISSING, INVALID, STALE }
data class QuoteObservation(val instrumentId:String,val value:BigDecimal?,val unit:String,val source:String,val eventTime:Instant?,val receivedAt:Instant,val quality:QuoteQuality) {
 init {
  require(instrumentId.isNotBlank() && unit.isNotBlank() && source.isNotBlank())
  if(quality==QuoteQuality.VALID) require(value!=null && value>=BigDecimal.ZERO)
  if(quality==QuoteQuality.MISSING || quality==QuoteQuality.INVALID) require(value==null)
 }
}
object QuoteFreshness {
 fun classify(quote:QuoteObservation,now:Instant,maxAge:Duration):QuoteQuality {
  require(!maxAge.isNegative && !maxAge.isZero)
  if(quote.receivedAt.isAfter(now) || quote.eventTime?.isAfter(now)==true) return QuoteQuality.INVALID
  if(quote.quality!=QuoteQuality.VALID) return quote.quality
  val event=quote.eventTime ?: return QuoteQuality.INVALID
  return if(Duration.between(event,now)>maxAge) QuoteQuality.STALE else QuoteQuality.VALID
 }
}
