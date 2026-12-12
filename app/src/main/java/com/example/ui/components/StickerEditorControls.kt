package com.example.ui.components

import android.graphics.Color as AndroidColor
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.processor.StickerTextLayer
import com.example.data.processor.TextOutlineMode

private val MEME_TEXT_COLORS = listOf(
    AndroidColor.WHITE,
    AndroidColor.parseColor("#111615"),
    AndroidColor.parseColor("#FFD600"),
    AndroidColor.parseColor("#00E676"),
    AndroidColor.parseColor("#00E5FF"),
    AndroidColor.parseColor("#FF5252"),
    AndroidColor.parseColor("#FF4081"),
    AndroidColor.parseColor("#FF9100"),
)

private val STICKER_EMOJIS = listOf(
    "😀", "😂", "🥰", "😎", "🤩", "😭", "🔥", "✨", "👍", "🙏", "🎉", "❤️",
)

@Composable
fun BackgroundEraserToolPanel(
    isRemovingBg: Boolean,
    isManualEraserActive: Boolean,
    brushRadius512: Float,
    canUndo: Boolean,
    onRunAutoCutout: () -> Unit,
    onToggleManualEraser: (Boolean) -> Unit,
    onBrushRadiusChange: (Float) -> Unit,
    onUndo: () -> Unit,
    onReset: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 2.dp,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.surfaceVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Button(
                onClick = onRunAutoCutout,
                enabled = !isRemovingBg,
                shape = RoundedCornerShape(14.dp),
                contentPadding = PaddingValues(vertical = 12.dp, horizontal = 18.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .minimumInteractiveComponentSize()
                    .testTag("auto_remove_bg_button"),
            ) {
                if (isRemovingBg) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.2.dp,
                        color = MaterialTheme.colorScheme.onPrimary,
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(stringResource(R.string.editor_auto_bg_processing))
                } else {
                    Icon(
                        imageVector = Icons.Filled.AutoFixHigh,
                        contentDescription = null,
                        modifier = Modifier.size(20.dp),
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(stringResource(R.string.editor_auto_bg_btn))
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .clickable { onToggleManualEraser(!isManualEraserActive) }
                    .padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.editor_eraser_toggle),
                        style = MaterialTheme.typography.titleSmall,
                    )
                    Text(
                        text = stringResource(
                            if (isManualEraserActive) {
                                R.string.editor_eraser_hint_active
                            } else {
                                R.string.editor_eraser_hint_idle
                            },
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = isManualEraserActive,
                    onCheckedChange = onToggleManualEraser,
                    modifier = Modifier.testTag("manual_eraser_switch"),
                )
            }

            if (isManualEraserActive) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = stringResource(
                            R.string.editor_brush_size_label,
                            (brushRadius512 * 2f).toInt(),
                        ),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Slider(
                        value = brushRadius512,
                        onValueChange = onBrushRadiusChange,
                        valueRange = 6f..48f,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("eraser_brush_slider"),
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedButton(
                    onClick = onUndo,
                    enabled = canUndo && !isRemovingBg,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .minimumInteractiveComponentSize()
                        .testTag("panel_undo_button"),
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.Undo,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(stringResource(R.string.editor_undo_btn))
                }

                OutlinedButton(
                    onClick = onReset,
                    enabled = canUndo && !isRemovingBg,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .minimumInteractiveComponentSize()
                        .testTag("panel_reset_button"),
                ) {
                    Icon(
                        imageVector = Icons.Filled.RestartAlt,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(stringResource(R.string.editor_reset_btn))
                }
            }
        }
    }
}

@Composable
fun MemeTextToolPanel(
    textLayers: List<StickerTextLayer>,
    selectedLayerId: String?,
    onAddTextLayer: () -> Unit,
    onSelectTextLayer: (String) -> Unit,
    onUpdateSelectedLayer: (StickerTextLayer) -> Unit,
    onDeleteSelectedLayer: () -> Unit,
) {
    val activeLayer = textLayers.firstOrNull { it.id == selectedLayerId } ?: textLayers.lastOrNull()

    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 2.dp,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.surfaceVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Button(
                    onClick = onAddTextLayer,
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("add_text_layer_button"),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Add,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(stringResource(R.string.editor_add_text_btn))
                }

                if (activeLayer != null) {
                    IconButton(
                        onClick = onDeleteSelectedLayer,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("delete_text_layer_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.DeleteOutline,
                            contentDescription = stringResource(R.string.editor_delete_text_cd),
                            tint = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            }

            if (textLayers.size > 1) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    textLayers.forEachIndexed { idx, layer ->
                        FilterChip(
                            selected = layer.id == activeLayer?.id,
                            onClick = { onSelectTextLayer(layer.id) },
                            label = {
                                Text(
                                    text = layer.text.ifBlank {
                                        stringResource(R.string.editor_text_layer_fallback, idx + 1)
                                    },
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                            modifier = Modifier.testTag("text_layer_chip_$idx"),
                        )
                    }
                }
            }

            if (activeLayer == null) {
                Text(
                    text = stringResource(R.string.editor_no_text_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                Text(
                    text = stringResource(R.string.editor_text_drag_hint),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                )

                OutlinedTextField(
                    value = activeLayer.text,
                    onValueChange = { updatedText ->
                        if (updatedText.length <= 48) {
                            onUpdateSelectedLayer(activeLayer.copy(text = updatedText))
                        }
                    },
                    label = { Text(stringResource(R.string.editor_text_input_label)) },
                    placeholder = { Text(stringResource(R.string.editor_text_input_placeholder)) },
                    maxLines = 2,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("meme_text_input"),
                )

                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = stringResource(
                            R.string.editor_text_size_label,
                            activeLayer.fontSize512.toInt(),
                        ),
                        style = MaterialTheme.typography.labelMedium,
                    )
                    Slider(
                        value = activeLayer.fontSize512,
                        onValueChange = { newSize ->
                            onUpdateSelectedLayer(activeLayer.copy(fontSize512 = newSize))
                        },
                        valueRange = 26f..110f,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("meme_text_size_slider"),
                    )
                }

                Text(
                    text = stringResource(R.string.editor_text_color_label),
                    style = MaterialTheme.typography.labelMedium,
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    MEME_TEXT_COLORS.forEachIndexed { idx, colorArgb ->
                        val isSelected = activeLayer.fillColorArgb == colorArgb
                        val composeColor = Color(colorArgb)
                        Box(
                            modifier = Modifier
                                .size(48.dp)
                                .clip(CircleShape)
                                .background(composeColor)
                                .border(
                                    width = if (isSelected) 3.dp else 1.dp,
                                    color = if (isSelected) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)
                                    },
                                    shape = CircleShape,
                                )
                                .clickable {
                                    onUpdateSelectedLayer(activeLayer.copy(fillColorArgb = colorArgb))
                                }
                                .testTag("meme_color_swatch_$idx"),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (isSelected) {
                                val checkTint = if (colorArgb == AndroidColor.WHITE ||
                                    colorArgb == AndroidColor.parseColor("#FFD600")
                                ) {
                                    Color.Black
                                } else {
                                    Color.White
                                }
                                Icon(
                                    imageVector = Icons.Filled.Check,
                                    contentDescription = null,
                                    tint = checkTint,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    }
                }

                Text(
                    text = stringResource(R.string.editor_text_outline_label),
                    style = MaterialTheme.typography.labelMedium,
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FilterChip(
                        selected = activeLayer.outlineMode == TextOutlineMode.AUTO_CONTRAST,
                        onClick = {
                            onUpdateSelectedLayer(
                                activeLayer.copy(outlineMode = TextOutlineMode.AUTO_CONTRAST),
                            )
                        },
                        label = { Text(stringResource(R.string.editor_outline_auto)) },
                        modifier = Modifier.testTag("outline_auto_chip"),
                    )
                    FilterChip(
                        selected = activeLayer.outlineMode == TextOutlineMode.BLACK_THICK,
                        onClick = {
                            onUpdateSelectedLayer(
                                activeLayer.copy(outlineMode = TextOutlineMode.BLACK_THICK),
                            )
                        },
                        label = { Text(stringResource(R.string.editor_outline_black)) },
                        modifier = Modifier.testTag("outline_black_chip"),
                    )
                    FilterChip(
                        selected = activeLayer.outlineMode == TextOutlineMode.WHITE_THICK,
                        onClick = {
                            onUpdateSelectedLayer(
                                activeLayer.copy(outlineMode = TextOutlineMode.WHITE_THICK),
                            )
                        },
                        label = { Text(stringResource(R.string.editor_outline_white)) },
                        modifier = Modifier.testTag("outline_white_chip"),
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun EmojiTagToolPanel(
    selectedEmojis: List<String>,
    onToggleEmoji: (String) -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 2.dp,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.surfaceVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.cropper_emoji_label),
                    style = MaterialTheme.typography.titleSmall,
                )
                Text(
                    text = stringResource(R.string.editor_emoji_count_ratio, selectedEmojis.size, 3),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                STICKER_EMOJIS.forEach { emoji ->
                    val isSelected = emoji in selectedEmojis
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(
                                if (isSelected) {
                                    MaterialTheme.colorScheme.primaryContainer
                                } else {
                                    MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
                                },
                            )
                            .border(
                                width = if (isSelected) 2.dp else 0.dp,
                                color = if (isSelected) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    Color.Transparent
                                },
                                shape = RoundedCornerShape(12.dp),
                            )
                            .clickable { onToggleEmoji(emoji) }
                            .testTag("emoji_chip_$emoji"),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = emoji,
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Normal,
                        )
                    }
                }
            }
        }
    }
}
