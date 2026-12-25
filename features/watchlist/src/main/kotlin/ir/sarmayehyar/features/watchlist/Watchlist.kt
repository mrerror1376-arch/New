package ir.sarmayehyar.features.watchlist
data class Watchlist(val id:String,val name:String,val instrumentIds:List<String> = emptyList()) {
 init { require(id.isNotBlank() && name.isNotBlank()); require(instrumentIds.none(String::isBlank)); require(instrumentIds.distinct().size==instrumentIds.size) }
 fun add(instrumentId:String):Watchlist { require(instrumentId.isNotBlank()); return if(instrumentId in instrumentIds) this else copy(instrumentIds=instrumentIds+instrumentId) }
 fun remove(instrumentId:String)=copy(instrumentIds=instrumentIds.filterNot { it==instrumentId })
 fun move(instrumentId:String,newIndex:Int):Watchlist {
  require(newIndex in instrumentIds.indices && instrumentId in instrumentIds)
  val items=instrumentIds.toMutableList(); items.remove(instrumentId); items.add(newIndex,instrumentId)
  return copy(instrumentIds=items)
 }
}
