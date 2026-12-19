package com.pureai.assistant

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DataUsage
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

internal object AiIcons {
    val Add: ImageVector get() = Icons.Default.Add
    val ArrowBack: ImageVector get() = Icons.AutoMirrored.Filled.ArrowBack
    val ArrowDownward: ImageVector get() = Icons.Default.ArrowDownward
    val AttachFile: ImageVector get() = Icons.Default.AttachFile
    val AutoAwesome: ImageVector get() = Icons.Default.AutoAwesome
    val Check: ImageVector get() = Icons.Default.Check
    val ChevronRight: ImageVector get() = Icons.Default.ChevronRight
    val CleaningServices: ImageVector get() = Icons.Default.CleaningServices
    val Close: ImageVector get() = Icons.Default.Close
    val ContentCopy: ImageVector get() = Icons.Default.ContentCopy
    val DataUsage: ImageVector get() = Icons.Default.DataUsage
    val Delete: ImageVector get() = Icons.Default.Delete
    val Edit: ImageVector get() = Icons.Default.Edit
    val Image: ImageVector get() = Icons.Default.Image
    val Info: ImageVector get() = Icons.Default.Info
    val Link: ImageVector get() = Icons.Default.Link
    val List: ImageVector get() = Icons.AutoMirrored.Filled.List
    val Refresh: ImageVector get() = Icons.Default.Refresh
    val Send: ImageVector get() = Icons.AutoMirrored.Filled.Send
    val Settings: ImageVector get() = Icons.Default.Settings
    val Star: ImageVector get() = Icons.Default.Star
    val StarOutline: ImageVector get() = Icons.Default.StarBorder
    val Stop: ImageVector get() = Icons.Default.Stop
    val Timer: ImageVector get() = Icons.Default.Timer
    val Undo: ImageVector get() = Icons.AutoMirrored.Filled.Undo
    val Warning: ImageVector get() = Icons.Default.Warning
}

internal fun showAiToast(context: Context, message: String) {
    Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
}

@Composable
internal fun Modifier.aiCardSurface(shape: Shape): Modifier =
    background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f), shape)

internal data class AiTopAction(
    val icon: ImageVector,
    val contentDescription: String?,
    val onClick: () -> Unit,
)

@Composable
internal fun AiChatTopBar(
    title: @Composable () -> Unit,
    left: AiTopAction,
    right: AiTopAction,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .heightIn(min = 52.dp)
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = left.onClick) {
            Icon(
                imageVector = left.icon,
                contentDescription = left.contentDescription,
                tint = MaterialTheme.colorScheme.onSurface,
            )
        }
        Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.Center) {
            title()
        }
        IconButton(onClick = right.onClick) {
            Icon(
                imageVector = right.icon,
                contentDescription = right.contentDescription,
                tint = MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}

@Composable
internal fun AiToggleIcon(
    on: Boolean,
    onIcon: ImageVector,
    offIcon: ImageVector,
    contentDescription: String?,
    tint: Color,
    modifier: Modifier = Modifier,
) {
    Icon(
        imageVector = if (on) onIcon else offIcon,
        contentDescription = contentDescription,
        tint = tint,
        modifier = modifier,
    )
}

@Composable
internal fun AiExpandArrow(
    expanded: Boolean,
    tint: Color,
    size: Dp,
) {
    Icon(
        imageVector = if (expanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
        contentDescription = null,
        tint = tint,
        modifier = Modifier.size(size),
    )
}

@Composable
internal fun AiLoading(
    modifier: Modifier = Modifier,
    size: Dp = 18.dp,
    color: Color = MaterialTheme.colorScheme.primary,
) {
    CircularProgressIndicator(
        modifier = modifier.size(size),
        color = color,
        strokeWidth = 2.dp,
    )
}

@Composable
internal fun AiProgressBar(
    progress: () -> Float,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.primary,
    trackColor: Color = MaterialTheme.colorScheme.surfaceVariant,
    height: Dp = 4.dp,
) {
    Box(
        modifier = modifier
            .height(height)
            .clip(RoundedCornerShape(50))
            .background(trackColor),
    ) {
        Box(
            modifier = Modifier
                .fillMaxHeight()
                .fillMaxWidth(progress().coerceIn(0f, 1f))
                .clip(RoundedCornerShape(50))
                .background(color),
        )
    }
}

@Composable
internal fun AiPrimaryButton(
    text: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Button(
        onClick = onClick,
        modifier = modifier.height(48.dp),
        enabled = enabled,
        shape = RoundedCornerShape(16.dp),
        contentPadding = PaddingValues(horizontal = 18.dp),
    ) {
        Text(text = text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
internal fun AiTonalButton(
    text: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    FilledTonalButton(
        onClick = onClick,
        modifier = modifier.height(44.dp),
        enabled = enabled,
        shape = RoundedCornerShape(14.dp),
        contentPadding = PaddingValues(horizontal = 14.dp),
    ) {
        Text(text = text, fontSize = 13.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
internal fun AiTextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String = "",
    singleLine: Boolean = false,
    keyboardType: KeyboardType = KeyboardType.Text,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    trailingContent: (@Composable () -> Unit)? = null,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier,
        placeholder = if (placeholder.isNotEmpty()) {
            { Text(text = placeholder, fontSize = 14.sp) }
        } else null,
        singleLine = singleLine,
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
        visualTransformation = visualTransformation,
        trailingIcon = trailingContent,
        shape = RoundedCornerShape(12.dp),
        textStyle = MaterialTheme.typography.bodyMedium,
    )
}

@Composable
internal fun AiBottomSheet(
    visible: Boolean = true,
    onDismissRequest: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    if (!visible) return
    Dialog(
        onDismissRequest = onDismissRequest,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.32f))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismissRequest,
                ),
            contentAlignment = Alignment.BottomCenter,
        ) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
                color = MaterialTheme.colorScheme.surface,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = {},
                        )
                        .navigationBarsPadding()
                        .imePadding()
                        .padding(horizontal = 20.dp, vertical = 16.dp),
                    content = content,
                )
            }
        }
    }
}

@Composable
internal fun AiInputDialog(
    visible: Boolean = true,
    onDismissRequest: () -> Unit,
    title: String,
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String = "",
    positiveButtonText: String = "保存",
    positiveEnabled: Boolean = true,
    onPositiveClick: () -> Unit,
) {
    if (!visible) return
    AlertDialog(
        onDismissRequest = onDismissRequest,
        title = { Text(text = title, fontSize = 17.sp, fontWeight = FontWeight.SemiBold) },
        text = {
            AiTextField(
                value = value,
                onValueChange = onValueChange,
                modifier = Modifier.fillMaxWidth(),
                placeholder = placeholder,
                singleLine = true,
            )
        },
        confirmButton = {
            TextButton(onClick = onPositiveClick, enabled = positiveEnabled) {
                Text(text = positiveButtonText)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismissRequest) {
                Text(text = "取消")
            }
        },
    )
}

@Composable
internal fun AiConfirmDialog(
    visible: Boolean = true,
    onDismissRequest: () -> Unit,
    title: String,
    text: String,
    negativeButtonText: String = "取消",
    positiveButtonText: String = "确定",
    onNegativeClick: () -> Unit,
    onPositiveClick: () -> Unit,
) {
    if (!visible) return
    AlertDialog(
        onDismissRequest = onDismissRequest,
        title = { Text(text = title, fontSize = 17.sp, fontWeight = FontWeight.SemiBold) },
        text = { Text(text = text, fontSize = 14.sp, lineHeight = 21.sp) },
        confirmButton = {
            TextButton(onClick = onPositiveClick) {
                Text(text = positiveButtonText, color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = {
            TextButton(onClick = onNegativeClick) {
                Text(text = negativeButtonText)
            }
        },
    )
}

@Composable
internal fun <T> AiEffectPicker(
    title: String,
    options: List<T>,
    selected: T,
    label: (T) -> String,
    preview: @Composable (T) -> Unit,
    onSelected: (T) -> Unit,
    columns: Int = 2,
) {
    val cs = MaterialTheme.colorScheme
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = title,
            fontSize = 13.sp,
            lineHeight = 18.sp,
            fontWeight = FontWeight.SemiBold,
            color = cs.onSurface,
        )
        Spacer(Modifier.height(8.dp))
        options.chunked(columns).forEach { row ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                row.forEach { opt ->
                    val isSelected = opt == selected
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(14.dp))
                            .background(
                                if (isSelected) cs.primaryContainer.copy(alpha = 0.7f)
                                else cs.surfaceVariant.copy(alpha = 0.5f),
                            )
                            .clickable { onSelected(opt) }
                            .padding(horizontal = 10.dp, vertical = 10.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(46.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(cs.surface),
                            contentAlignment = Alignment.Center,
                        ) {
                            preview(opt)
                        }
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = label(opt),
                            fontSize = 11.sp,
                            lineHeight = 15.sp,
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (isSelected) cs.primary else cs.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
                if (row.size < columns) {
                    repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}
