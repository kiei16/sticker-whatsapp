package com.example.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.ui.theme.CheckerboardDarkA
import com.example.ui.theme.CheckerboardDarkB
import com.example.ui.theme.CheckerboardLightA
import com.example.ui.theme.CheckerboardLightB
import kotlin.math.ceil

@Composable
fun CheckerboardBackground(
    modifier: Modifier = Modifier,
    cellSize: Dp = 10.dp,
) {
    val isDark = isSystemInDarkTheme()
    val colorA = if (isDark) CheckerboardDarkA else CheckerboardLightA
    val colorB = if (isDark) CheckerboardDarkB else CheckerboardLightB

    Canvas(modifier = modifier) {
        val cellPx = cellSize.toPx().coerceAtLeast(4f)
        val cols = ceil(size.width / cellPx).toInt()
        val rows = ceil(size.height / cellPx).toInt()
        drawRect(color = colorB)
        for (row in 0 until rows) {
            for (col in 0 until cols) {
                if ((row + col) % 2 == 0) {
                    val x = col * cellPx
                    val y = row * cellPx
                    val w = (size.width - x).coerceAtMost(cellPx)
                    val h = (size.height - y).coerceAtMost(cellPx)
                    drawRect(
                        color = colorA,
                        topLeft = Offset(x, y),
                        size = Size(w, h),
                    )
                }
            }
        }
    }
}
