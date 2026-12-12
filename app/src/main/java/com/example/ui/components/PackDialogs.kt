package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.GifBox
import androidx.compose.material.icons.filled.Image
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.example.BuildConfig
import com.example.R
import com.example.data.local.StickerPackWithStickers
import com.example.data.processor.StickerImageProcessor
import com.example.provider.StickerContentProvider
import com.example.provider.WhatsAppIntentPayload
import com.example.provider.WhatsAppTargetApp

@Composable
fun CreateOrEditPackDialog(
    initialName: String = "",
    initialPublisher: String = "",
    initialIsAnimatedPack: Boolean = false,
    isEditMode: Boolean = false,
    onDismiss: () -> Unit,
    onConfirm: (name: String, publisher: String, isAnimatedPack: Boolean) -> Unit,
) {
    var packName by remember(initialName) { mutableStateOf(initialName) }
    var publisher by remember(initialPublisher) { mutableStateOf(initialPublisher) }
    var isAnimatedPack by remember(initialIsAnimatedPack) { mutableStateOf(initialIsAnimatedPack) }
    var showValidationError by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = stringResource(
                    if (isEditMode) R.string.dialog_edit_pack_title else R.string.dialog_new_pack_title,
                ),
                style = MaterialTheme.typography.titleLarge,
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (!isEditMode) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = stringResource(R.string.field_pack_type_label),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            FilterChip(
                                selected = !isAnimatedPack,
                                onClick = { isAnimatedPack = false },
                                leadingIcon = {
                                    Icon(
                                        imageVector = if (!isAnimatedPack) Icons.Filled.Check else Icons.Filled.Image,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                    )
                                },
                                label = { Text(stringResource(R.string.pack_type_static_option)) },
                                modifier = Modifier
                                    .weight(1f)
                                    .minimumInteractiveComponentSize()
                                    .testTag("pack_type_static_chip"),
                            )
                            FilterChip(
                                selected = isAnimatedPack,
                                onClick = { isAnimatedPack = true },
                                leadingIcon = {
                                    Icon(
                                        imageVector = if (isAnimatedPack) Icons.Filled.Check else Icons.Filled.GifBox,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                    )
                                },
                                label = { Text(stringResource(R.string.pack_type_animated_option)) },
                                modifier = Modifier
                                    .weight(1f)
                                    .minimumInteractiveComponentSize()
                                    .testTag("pack_type_animated_chip"),
                            )
                        }
                        Text(
                            text = stringResource(
                                if (isAnimatedPack) {
                                    R.string.pack_type_animated_hint
                                } else {
                                    R.string.pack_type_static_hint
                                },
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                OutlinedTextField(
                    value = packName,
                    onValueChange = {
                        if (it.length <= 128) {
                            packName = it
                            showValidationError = false
                        }
                    },
                    label = { Text(stringResource(R.string.field_pack_name_label)) },
                    placeholder = { Text(stringResource(R.string.field_pack_name_placeholder)) },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("pack_name_input"),
                )

                OutlinedTextField(
                    value = publisher,
                    onValueChange = {
                        if (it.length <= 128) {
                            publisher = it
                            showValidationError = false
                        }
                    },
                    label = { Text(stringResource(R.string.field_publisher_label)) },
                    placeholder = { Text(stringResource(R.string.field_publisher_placeholder)) },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("publisher_name_input"),
                )

                if (showValidationError) {
                    Text(
                        text = stringResource(R.string.error_pack_fields_required),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (packName.isBlank() || publisher.isBlank()) {
                        showValidationError = true
                    } else {
                        onConfirm(packName.trim(), publisher.trim(), isAnimatedPack)
                    }
                },
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("confirm_pack_dialog_button"),
            ) {
                Text(
                    text = stringResource(
                        if (isEditMode) R.string.btn_save else R.string.btn_create,
                    ),
                )
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("cancel_pack_dialog_button"),
            ) {
                Text(stringResource(R.string.btn_cancel))
            }
        },
    )
}

@Composable
fun DeletePackConfirmDialog(
    packName: String,
    onDismiss: () -> Unit,
    onConfirmDelete: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.delete_pack_confirm_title)) },
        text = { Text(stringResource(R.string.delete_pack_confirm_body, packName)) },
        confirmButton = {
            Button(
                onClick = onConfirmDelete,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError,
                ),
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("confirm_delete_pack_button"),
            ) {
                Text(stringResource(R.string.btn_delete))
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.minimumInteractiveComponentSize(),
            ) {
                Text(stringResource(R.string.btn_cancel))
            }
        },
    )
}

@Composable
fun ChooseWhatsAppAppDialog(
    onDismiss: () -> Unit,
    onSelectApp: (WhatsAppTargetApp) -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.choose_whatsapp_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(
                    onClick = { onSelectApp(WhatsAppTargetApp.CONSUMER) },
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .minimumInteractiveComponentSize()
                        .testTag("choose_whatsapp_consumer_button"),
                ) {
                    Text(stringResource(R.string.choose_whatsapp_consumer))
                }
                OutlinedButton(
                    onClick = { onSelectApp(WhatsAppTargetApp.BUSINESS) },
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .minimumInteractiveComponentSize()
                        .testTag("choose_whatsapp_business_button"),
                ) {
                    Text(stringResource(R.string.choose_whatsapp_business))
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.minimumInteractiveComponentSize(),
            ) {
                Text(stringResource(R.string.btn_cancel))
            }
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WhatsAppContractBottomSheet(
    packWithStickers: StickerPackWithStickers,
    dispatchedPayload: WhatsAppIntentPayload?,
    onDismiss: () -> Unit,
) {
    val pack = packWithStickers.pack
    val sortedStickers = packWithStickers.sortedStickers
    val authority = BuildConfig.CONTENT_PROVIDER_AUTHORITY
    val metadataUri = StickerContentProvider.buildSinglePackMetadataUri(pack.identifier, authority)
    val stickersUri = StickerContentProvider.buildStickersUri(pack.identifier, authority)
    val trayUri = if (pack.trayImageFile.isNotBlank()) {
        StickerContentProvider.buildStickerAssetUri(pack.identifier, pack.trayImageFile, authority).toString()
    } else {
        stringResource(R.string.contract_value_empty)
    }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = if (dispatchedPayload != null) {
                    stringResource(R.string.whatsapp_not_installed_title)
                } else {
                    stringResource(R.string.diagnostics_sheet_title)
                },
                style = MaterialTheme.typography.titleLarge,
            )

            if (dispatchedPayload != null) {
                Text(
                    text = stringResource(R.string.whatsapp_not_installed_body),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    ContractKeyValueRow(
                        stringResource(R.string.contract_label_intent_action),
                        stringResource(R.string.contract_value_intent_action),
                    )
                    ContractKeyValueRow(
                        stringResource(R.string.contract_label_pack_id),
                        pack.identifier,
                    )
                    ContractKeyValueRow(
                        stringResource(R.string.contract_label_pack_authority),
                        authority,
                    )
                    ContractKeyValueRow(
                        stringResource(R.string.contract_label_pack_name),
                        pack.name,
                    )
                    ContractKeyValueRow(
                        stringResource(R.string.contract_label_animated_flag),
                        stringResource(
                            if (pack.isAnimatedPack) {
                                R.string.contract_value_animated_pack
                            } else {
                                R.string.contract_value_static_pack
                            },
                        ),
                    )
                    HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                    ContractKeyValueRow(
                        stringResource(R.string.contract_label_read_permission),
                        stringResource(R.string.contract_value_read_permission),
                    )
                    ContractKeyValueRow(
                        stringResource(R.string.contract_label_metadata_uri),
                        metadataUri.toString(),
                    )
                    ContractKeyValueRow(
                        stringResource(R.string.contract_label_stickers_uri),
                        stickersUri.toString(),
                    )
                    ContractKeyValueRow(
                        stringResource(R.string.contract_label_tray_icon),
                        stringResource(
                            R.string.contract_value_tray_with_size,
                            trayUri,
                            StickerImageProcessor.formatFileSize(pack.trayImageSizeBytes),
                        ),
                    )
                    ContractKeyValueRow(
                        stringResource(R.string.contract_label_total_webp),
                        if (pack.isAnimatedPack) {
                            stringResource(
                                R.string.contract_value_total_animated_webp,
                                sortedStickers.size,
                            )
                        } else {
                            stringResource(
                                R.string.contract_value_total_static_webp,
                                sortedStickers.size,
                            )
                        },
                    )
                }
            }

            Button(
                onClick = onDismiss,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .minimumInteractiveComponentSize()
                    .testTag("close_contract_sheet_button"),
            ) {
                Text(stringResource(R.string.btn_close))
            }

            Spacer(modifier = Modifier.height(8.dp))
        }
    }
}

@Composable
private fun ContractKeyValueRow(
    label: String,
    value: String,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.primary,
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.7f))
                .padding(horizontal = 8.dp, vertical = 4.dp),
        ) {
            Text(
                text = value,
                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}
