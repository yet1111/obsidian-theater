package com.ye.zhijiantheater.ui.screens.reader

internal fun safeRevealEnd(text: String, targetChars: Int): Int {
    val end = targetChars.coerceIn(0, text.length)
    return if (end > 0 && Character.isHighSurrogate(text[end - 1])) end - 1 else end
}

internal fun revealCaughtUp(text: String, revealed: Float, displayed: Int): Boolean =
    revealed >= text.length.toFloat() && displayed == safeRevealEnd(text, text.length)

internal fun advanceReveal(revealed: Float, length: Int, dt: Float): Float {
    val target = length.toFloat()
    val backlog = target - revealed
    if (backlog <= 0.01f) return target
    val cps = when {
        backlog > 220f -> backlog * 7.5f
        backlog > 60f -> 120f + (backlog - 60f) * 3.8f
        backlog > 12f -> 48f + (backlog - 12f) * 1.5f
        else -> 28f + backlog * 1.8f
    }
    return (revealed + cps * dt).coerceAtMost(target)
}
