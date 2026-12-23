package com.rimon.smartfamily.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties

/**
 * 2.9: the dialog of the whole app. The system's own handling pushed a long dialog up under the clock when the keyboard
 * opened; here the dialog keeps between the clock and the keyboard (or the navigation buttons) and its content scrolls.
 */
@Composable
fun AlertDialog(
    onDismissRequest: () -> Unit,
    confirmButton: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    dismissButton: @Composable (() -> Unit)? = null,
    icon: @Composable (() -> Unit)? = null,
    title: @Composable (() -> Unit)? = null,
    text: @Composable (() -> Unit)? = null,
    properties: DialogProperties = DialogProperties(),
) = androidx.compose.material3.AlertDialog(
    onDismissRequest = onDismissRequest,
    confirmButton = confirmButton,
    modifier = Modifier.statusBarsPadding().navigationBarsPadding().imePadding().padding(vertical = 8.dp).then(modifier),
    dismissButton = dismissButton,
    icon = icon,
    title = title?.let { t -> { Box(Modifier.testTag("dialog_title")) { t() } } },
    text = text,
    properties = DialogProperties(properties.dismissOnBackPress, properties.dismissOnClickOutside, properties.securePolicy, properties.usePlatformDefaultWidth, decorFitsSystemWindows = false),
)
