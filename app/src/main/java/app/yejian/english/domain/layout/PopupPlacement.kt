package app.yejian.english.domain.layout

enum class Placement { BELOW, ABOVE, BOTTOM_SHEET }
data class PlacementResult(val placement: Placement, val scrollBy: Int)

/** 浮层防遮挡：优先下方，其次上方，否则底部半屏并把原句滚入可见区。 */
object PopupPlacement {
    fun place(anchorTop: Int, anchorBottom: Int, popupHeight: Int, viewportHeight: Int, margin: Int = 8): PlacementResult {
        if (anchorBottom + margin + popupHeight <= viewportHeight) return PlacementResult(Placement.BELOW, 0)
        if (anchorTop - margin - popupHeight >= 0) return PlacementResult(Placement.ABOVE, 0)
        val sheetTop = viewportHeight / 2
        val scroll = if (anchorBottom + margin > sheetTop) anchorBottom + margin - sheetTop else 0
        return PlacementResult(Placement.BOTTOM_SHEET, scroll)
    }
}
