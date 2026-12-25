package ir.sarmayehyar.features.portfolio
import java.math.BigDecimal
import java.time.Instant
enum class TransactionSide { BUY, SELL }
data class PortfolioTransaction(val assetId:String,val side:TransactionSide,val quantity:BigDecimal,val unitPrice:BigDecimal,val occurredAt:Instant) {
 init { require(assetId.isNotBlank()); require(quantity > BigDecimal.ZERO); require(unitPrice >= BigDecimal.ZERO) }
}
data class Holding(val assetId:String,val quantity:BigDecimal)
object PortfolioLedger {
 fun holdings(transactions:List<PortfolioTransaction>):List<Holding> {
  val balances=linkedMapOf<String,BigDecimal>()
  transactions.sortedBy { it.occurredAt }.forEach { tx ->
   val delta=if(tx.side==TransactionSide.BUY) tx.quantity else tx.quantity.negate()
   val next=(balances[tx.assetId] ?: BigDecimal.ZERO).add(delta)
   require(next >= BigDecimal.ZERO) { "sale exceeds available quantity for ${tx.assetId}" }
   balances[tx.assetId]=next
  }
  return balances.map { Holding(it.key,it.value) }.filter { it.quantity > BigDecimal.ZERO }
 }
}
