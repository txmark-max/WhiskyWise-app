package com.whiskywise.app.ui.collection

import com.whiskywise.app.model.Whisky

internal enum class InventoryColor { NORMAL, GREEN, YELLOW, RED }

internal fun Whisky.inventoryColor(): InventoryColor {
    val level = remainingPercent ?: when (status) {
        "stashed" -> 100
        "finished" -> 0
        else -> null
    }
    return when {
        wishlist -> InventoryColor.NORMAL
        (backupCount ?: 0) > 0 -> InventoryColor.GREEN
        level != null && level < 15 -> InventoryColor.RED
        status == "open" && level != null && level > 50 -> InventoryColor.GREEN
        status == "open" && level != null && level in 15..50 -> InventoryColor.YELLOW
        else -> InventoryColor.NORMAL
    }
}
