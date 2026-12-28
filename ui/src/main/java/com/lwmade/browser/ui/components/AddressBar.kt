package com.lwmade.browser.ui.components

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.lwmade.browser.privacy.UrlUtils

/**
 * Omnibox. Shows the current page URL (or search hint on a new tab);
 * submitting sends the raw text to the ViewModel, which resolves it to a
 * URL or search query (see browser/UrlResolver).
 */
@Composable
fun AddressBar(
    tabId: String,
    url: String,
    isPrivate: Boolean,
    onNavigate: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    var text by remember(tabId) { mutableStateOf(url) }
    var focused by remember(tabId) { mutableStateOf(false) }
    val focusManager = LocalFocusManager.current

    LaunchedEffect(url, focused) {
        if (!focused) text = url
    }

    val isSecure = UrlUtils.schemeOf(url) == "https"
    val placeholder = "Search or enter address"

    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        OutlinedTextField(
            value = text,
            onValueChange = { text = it },
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 8.dp, vertical = 4.dp)
                .onFocusChanged { focused = it.isFocused },
            // One line, ellipsised: on narrow widths the hint otherwise wraps
            // and inflates the omnibox to twice its intended height.
            placeholder = {
                // Explicit opaque color: the default placeholder alpha can drop
                // below WCAG AA contrast on the tonal container.
                Text(
                    placeholder,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            },
            leadingIcon = {
                val iconTint = MaterialTheme.colorScheme.onSurfaceVariant
                when {
                    url.isBlank() -> Icon(Icons.Default.Search, contentDescription = "Search", tint = iconTint)
                    isSecure -> Icon(Icons.Default.Lock, contentDescription = "Secure connection", tint = iconTint)
                    UrlUtils.schemeOf(url) == "http" -> Icon(
                        Icons.Default.Warning,
                        contentDescription = "Not secure",
                        tint = MaterialTheme.colorScheme.error,
                    )
                    else -> Icon(Icons.Default.Search, contentDescription = "Search", tint = iconTint)
                }
            },
            trailingIcon = if (focused && text.isNotEmpty()) {
                {
                    IconButton(onClick = { text = "" }) {
                        Icon(Icons.Default.Close, contentDescription = "Clear")
                    }
                }
            } else {
                null
            },
            singleLine = true,
            // Deliberately not a full pill (theme shapes cap rounding at 16dp);
            // a utility omnibox reads better as a rounded rectangle.
            shape = MaterialTheme.shapes.large,
            // Tonal container (not an outlined box): resting state reads as a
            // recessed field on the toolbar surface; focus lifts one tonal
            // step and shows the primary border.
            colors = OutlinedTextFieldDefaults.colors(
                focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                focusedBorderColor = MaterialTheme.colorScheme.primary,
                unfocusedBorderColor = Color.Transparent,
            ),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
            keyboardActions = KeyboardActions(
                onGo = {
                    onNavigate(text)
                    focusManager.clearFocus()
                },
            ),
        )
    }
}
