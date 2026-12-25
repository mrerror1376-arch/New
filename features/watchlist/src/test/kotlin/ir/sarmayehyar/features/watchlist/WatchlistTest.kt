package ir.sarmayehyar.features.watchlist
import kotlin.test.Test
import kotlin.test.assertEquals
class WatchlistTest {
 @Test fun preservesUniqueOrder(){ val w=Watchlist("main","اصلی").add("FOLD").add("FMLI").add("FOLD").move("FMLI",0); assertEquals(listOf("FMLI","FOLD"),w.instrumentIds); assertEquals(listOf("FOLD"),w.remove("FMLI").instrumentIds) }
}
