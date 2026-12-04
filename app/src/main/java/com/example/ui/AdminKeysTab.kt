package com.example.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AddCircle
import androidx.compose.material.icons.rounded.AdminPanelSettings
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.AccessKey
import com.example.data.AccessKeyRepository
import com.example.data.UiState
import java.util.concurrent.TimeUnit

enum class DurationUnit(val label: String, val multiplierMinutes: Long) {
    MINUTES("Minutes", 1L),
    HOURS("Hours", 60L),
    DAYS("Days", 1440L)
}

private data class DurationPreset(
    val label: String,
    val amount: Long,
    val unit: DurationUnit
)

private val DURATION_PRESETS = listOf(
    DurationPreset("15m", 15L, DurationUnit.MINUTES),
    DurationPreset("1h", 1L, DurationUnit.HOURS),
    DurationPreset("24h", 24L, DurationUnit.HOURS),
    DurationPreset("7d", 7L, DurationUnit.DAYS),
    DurationPreset("30d", 30L, DurationUnit.DAYS)
)

@Composable
fun AdminKeysTab(
    keysState: UiState<List<AccessKey>>,
    nowMillis: Long,
    actionMessage: String?,
    onDismissMessage: () -> Unit,
    onCreateKey: (label: String, durationMinutes: Long, customCode: String?) -> Unit,
    onAdjustDuration: (keyCode: String, durationMinutes: Long) -> Unit,
    onSetActive: (keyCode: String, active: Boolean) -> Unit,
    onDeleteKey: (keyCode: String) -> Unit
) {
    val context = LocalContext.current
    var labelInput by rememberSaveable { mutableStateOf("") }
    var durationAmountInput by rememberSaveable { mutableStateOf("24") }
    var durationUnit by rememberSaveable { mutableStateOf(DurationUnit.HOURS) }
    var customCodeInput by rememberSaveable { mutableStateOf("") }
    var editingKey by remember { mutableStateOf<AccessKey?>(null) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, MaterialTheme.colorScheme.secondary, RoundedCornerShape(20.dp)),
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.AdminPanelSettings,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.secondary
                        )
                        Text(
                            text = stringResource(R.string.admin_badge_permanent),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.secondary
                        )
                    }

                    Text(
                        text = stringResource(R.string.create_key_title),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onBackground
                    )

                    OutlinedTextField(
                        value = labelInput,
                        onValueChange = { labelInput = it.take(60) },
                        label = { Text(stringResource(R.string.key_label_hint)) },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("admin_key_label_input")
                    )

                    Text(
                        text = "Quick Presets",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        DURATION_PRESETS.forEach { preset ->
                            val selected = durationAmountInput == preset.amount.toString() &&
                                durationUnit == preset.unit
                            FilterChip(
                                selected = selected,
                                onClick = {
                                    durationAmountInput = preset.amount.toString()
                                    durationUnit = preset.unit
                                },
                                label = { Text(preset.label) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                    selectedLabelColor = MaterialTheme.colorScheme.primary
                                )
                            )
                        }
                    }

                    Text(
                        text = "Duration Unit",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        DurationUnit.entries.forEach { unit ->
                            FilterChip(
                                selected = durationUnit == unit,
                                onClick = { durationUnit = unit },
                                label = { Text(unit.label) },
                                modifier = Modifier.weight(1f),
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                                    selectedLabelColor = MaterialTheme.colorScheme.secondary
                                )
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        OutlinedTextField(
                            value = durationAmountInput,
                            onValueChange = { v -> durationAmountInput = v.filter { it.isDigit() }.take(6) },
                            label = { Text(durationUnit.label) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("admin_duration_input")
                        )
                        OutlinedTextField(
                            value = customCodeInput,
                            onValueChange = { v ->
                                customCodeInput = v.uppercase().filter {
                                    it.isLetterOrDigit() || it == '-' || it == '_'
                                }.take(24)
                            },
                            label = { Text("Custom Key (opt)") },
                            singleLine = true,
                            modifier = Modifier.weight(1.3f)
                        )
                    }

                    if (!actionMessage.isNullOrBlank()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(MaterialTheme.colorScheme.primaryContainer)
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = actionMessage,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(onClick = onDismissMessage) {
                                Text("OK")
                            }
                        }
                    }

                    Button(
                        onClick = {
                            val amount = (durationAmountInput.toLongOrNull() ?: 1L).coerceAtLeast(1L)
                            val totalMinutes = (amount * durationUnit.multiplierMinutes)
                                .coerceIn(1L, AccessKeyRepository.MAX_DURATION_MINUTES)
                            onCreateKey(labelInput, totalMinutes, customCodeInput.ifBlank { null })
                            labelInput = ""
                            customCodeInput = ""
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(50.dp)
                            .testTag("create_timed_key_button"),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.secondary,
                            contentColor = MaterialTheme.colorScheme.onSecondary
                        )
                    ) {
                        Icon(Icons.Rounded.AddCircle, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = stringResource(R.string.generate_key_button),
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }

        when (keysState) {
            UiState.Loading -> {
                item {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(24.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                    }
                }
            }
            is UiState.Error -> {
                item {
                    Text(
                        text = keysState.message,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(MaterialTheme.colorScheme.errorContainer)
                            .padding(14.dp)
                    )
                }
            }
            is UiState.Success -> {
                val keys = keysState.data
                item {
                    Text(
                        text = "Issued Keys (${keys.size})",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                }

                if (keys.isEmpty()) {
                    item {
                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(18.dp)),
                            shape = RoundedCornerShape(18.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                        ) {
                            Text(
                                text = "No temporary keys created yet. Pick 24h, 30d, or any custom duration above.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(20.dp)
                            )
                        }
                    }
                } else {
                    items(keys, key = { it.keyCode }) { key ->
                        AdminKeyCard(
                            key = key,
                            nowMillis = nowMillis,
                            onCopy = {
                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                cm.setPrimaryClip(ClipData.newPlainText("Access Key", key.keyCode))
                                Toast.makeText(context, "Copied ${key.keyCode}", Toast.LENGTH_SHORT).show()
                            },
                            onAdjustDurationClick = { editingKey = key },
                            onToggleActive = { onSetActive(key.keyCode, !key.active) },
                            onDelete = { onDeleteKey(key.keyCode) }
                        )
                    }
                }
            }
        }
    }

    editingKey?.let { targetKey ->
        AdjustDurationDialog(
            key = targetKey,
            onDismiss = { editingKey = null },
            onConfirm = { newMinutes ->
                onAdjustDuration(targetKey.keyCode, newMinutes)
                editingKey = null
            }
        )
    }
}

@Composable
private fun AdminKeyCard(
    key: AccessKey,
    nowMillis: Long,
    onCopy: () -> Unit,
    onAdjustDurationClick: () -> Unit,
    onToggleActive: () -> Unit,
    onDelete: () -> Unit
) {
    val expired = key.isExpired(nowMillis)
    val remainingMs = (key.expiresAtMillis - nowMillis).coerceAtLeast(0L)
    val (statusText, statusBg, statusFg) = when {
        !key.active -> Triple(
            "DEACTIVATED",
            MaterialTheme.colorScheme.errorContainer,
            MaterialTheme.colorScheme.error
        )
        expired -> Triple(
            "EXPIRED",
            MaterialTheme.colorScheme.secondaryContainer,
            MaterialTheme.colorScheme.secondary
        )
        else -> Triple(
            "ACTIVE · ${formatDurationRemaining(remainingMs)}",
            MaterialTheme.colorScheme.tertiaryContainer,
            MaterialTheme.colorScheme.tertiary
        )
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(18.dp)),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = key.keyCode,
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontFamily = com.example.ui.theme.JetBrainsMonoFamily
                        ),
                        color = MaterialTheme.colorScheme.primary
                    )
                    if (key.label.isNotBlank()) {
                        Text(
                            text = key.label,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                IconButton(onClick = onCopy) {
                    Icon(
                        imageVector = Icons.Rounded.ContentCopy,
                        contentDescription = "Copy ${key.keyCode}",
                        tint = MaterialTheme.colorScheme.primary
                    )
                }
                IconButton(onClick = onDelete) {
                    Icon(
                        imageVector = Icons.Rounded.DeleteOutline,
                        contentDescription = "Delete ${key.keyCode}",
                        tint = MaterialTheme.colorScheme.error
                    )
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = statusText,
                    style = MaterialTheme.typography.labelSmall,
                    color = statusFg,
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(statusBg)
                        .padding(horizontal = 10.dp, vertical = 4.dp)
                )
                Text(
                    text = "Set: ${formatDurationLabel(key.durationMinutes)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = onAdjustDurationClick,
                    modifier = Modifier
                        .weight(1f)
                        .height(44.dp),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Icon(Icons.Rounded.Schedule, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Adjust Time", style = MaterialTheme.typography.labelMedium)
                }

                Button(
                    onClick = onToggleActive,
                    modifier = Modifier
                        .weight(1f)
                        .height(44.dp),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (key.active) MaterialTheme.colorScheme.errorContainer
                        else MaterialTheme.colorScheme.tertiaryContainer,
                        contentColor = if (key.active) MaterialTheme.colorScheme.error
                        else MaterialTheme.colorScheme.tertiary
                    )
                ) {
                    Icon(
                        imageVector = if (key.active) Icons.Rounded.Block else Icons.Rounded.CheckCircle,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = if (key.active) "Deactivate" else "Reactivate",
                        style = MaterialTheme.typography.labelMedium
                    )
                }
            }
        }
    }
}

@Composable
private fun AdjustDurationDialog(
    key: AccessKey,
    onDismiss: () -> Unit,
    onConfirm: (Long) -> Unit
) {
    val initialUnit = when {
        key.durationMinutes % 1440L == 0L -> DurationUnit.DAYS
        key.durationMinutes % 60L == 0L -> DurationUnit.HOURS
        else -> DurationUnit.MINUTES
    }
    val initialAmount = (key.durationMinutes / initialUnit.multiplierMinutes).coerceAtLeast(1L)

    var amountInput by rememberSaveable(key.keyCode) { mutableStateOf(initialAmount.toString()) }
    var unit by rememberSaveable(key.keyCode) { mutableStateOf(initialUnit) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Adjust Duration · ${key.keyCode}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Reset countdown from now using presets or any custom duration.",
                    style = MaterialTheme.typography.bodyMedium
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    DURATION_PRESETS.forEach { preset ->
                        FilterChip(
                            selected = amountInput == preset.amount.toString() && unit == preset.unit,
                            onClick = {
                                amountInput = preset.amount.toString()
                                unit = preset.unit
                            },
                            label = { Text(preset.label) }
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    DurationUnit.entries.forEach { candidate ->
                        FilterChip(
                            selected = unit == candidate,
                            onClick = { unit = candidate },
                            label = { Text(candidate.label) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
                OutlinedTextField(
                    value = amountInput,
                    onValueChange = { v -> amountInput = v.filter { it.isDigit() }.take(6) },
                    label = { Text("Duration (${unit.label})") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val amount = (amountInput.toLongOrNull() ?: 1L).coerceAtLeast(1L)
                    val totalMinutes = (amount * unit.multiplierMinutes)
                        .coerceIn(1L, AccessKeyRepository.MAX_DURATION_MINUTES)
                    onConfirm(totalMinutes)
                }
            ) {
                Text("Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}

fun formatDurationLabel(minutes: Long): String {
    return when {
        minutes % 1440L == 0L -> "${minutes / 1440L}d"
        minutes % 60L == 0L -> "${minutes / 60L}h"
        else -> "${minutes}m"
    }
}

fun formatDurationRemaining(millis: Long): String {
    if (millis <= 0L) return "0s"
    val totalSec = TimeUnit.MILLISECONDS.toSeconds(millis)
    val days = totalSec / 86400
    val hours = (totalSec % 86400) / 3600
    val mins = (totalSec % 3600) / 60
    val secs = totalSec % 60
    return when {
        days > 0 -> "${days}d ${hours}h"
        hours > 0 -> "${hours}h ${mins}m"
        mins > 0 -> "${mins}m ${secs}s"
        else -> "${secs}s"
    }
}
