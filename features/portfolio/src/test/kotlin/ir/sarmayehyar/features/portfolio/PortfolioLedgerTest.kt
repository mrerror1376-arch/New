package ir.sarmayehyar.features.portfolio
import java.math.BigDecimal
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
class PortfolioLedgerTest {
 private val t=Instant.parse("2026-01-01T10:00:00Z")
 private fun tx(side:TransactionSide,q:String,s:Long=0)=PortfolioTransaction("FOLD",side,BigDecimal(q),BigDecimal("100"),t.plusSeconds(s))
 @Test fun aggregatesInTimeOrder(){ assertEquals(BigDecimal("3"),PortfolioLedger.holdings(listOf(tx(TransactionSide.SELL,"2",2),tx(TransactionSide.BUY,"5"))).single().quantity) }
 @Test fun rejectsOverselling(){ assertFailsWith<IllegalArgumentException>{PortfolioLedger.holdings(listOf(tx(TransactionSide.BUY,"1"),tx(TransactionSide.SELL,"2",1)))} }
}
