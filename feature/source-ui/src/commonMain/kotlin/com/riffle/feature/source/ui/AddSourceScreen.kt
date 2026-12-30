package com.riffle.feature.source.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.riffle.core.domain.AddSourceCopy
import com.riffle.core.domain.PendingSource
import com.riffle.core.domain.WebSourceDescriptor
import com.riffle.core.domain.WebSourceDescriptors
import com.riffle.core.models.InsecureConnectionType
import com.riffle.feature.designsystem.RiffleIcons
import com.riffle.feature.designsystem.TabletContentWidthContainer
import com.riffle.feature.designsystem.TestTags
import com.riffle.feature.designsystem.generated.resources.ui_back
import com.riffle.feature.designsystem.generated.resources.ui_cancel
import com.riffle.feature.designsystem.generated.resources.ui_save
import com.riffle.feature.source.ui.generated.resources.Res
import com.riffle.feature.source.ui.generated.resources.ui_add_webdav
import com.riffle.feature.source.ui.generated.resources.ui_browser_sign_in_waiting
import com.riffle.feature.source.ui.generated.resources.ui_choose_scheme
import com.riffle.feature.source.ui.generated.resources.ui_connect
import com.riffle.feature.source.ui.generated.resources.ui_connect_anyway
import com.riffle.feature.source.ui.generated.resources.ui_disable_sync
import com.riffle.feature.source.ui.generated.resources.ui_edit_webdav
import com.riffle.feature.source.ui.generated.resources.ui_insecure_connection
import com.riffle.feature.source.ui.generated.resources.ui_insecure_http_description
import com.riffle.feature.source.ui.generated.resources.ui_last_sync_value
import com.riffle.feature.source.ui.generated.resources.ui_password
import com.riffle.feature.source.ui.generated.resources.ui_pending_will_retry_automatically
import com.riffle.feature.source.ui.generated.resources.ui_sign_in_with_sso
import com.riffle.feature.source.ui.generated.resources.ui_sync_error
import com.riffle.feature.source.ui.generated.resources.ui_synced_via_webdav
import com.riffle.feature.source.ui.generated.resources.ui_untrusted_certificate
import com.riffle.feature.source.ui.generated.resources.ui_untrusted_certificate_description
import com.riffle.feature.source.ui.generated.resources.ui_username
import com.riffle.feature.source.ui.generated.resources.ui_webdav_add_source_help_text
import com.riffle.feature.source.ui.generated.resources.ui_webdav_url
import org.jetbrains.compose.resources.stringResource
import com.riffle.feature.designsystem.generated.resources.Res as DsRes

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddSourceScreen(
    isExpandedWidth: Boolean,
    onNavigateBack: () -> Unit,
    onAuthenticated: (PendingSource) -> Unit,
    onAutoCompleted: () -> Unit,
    viewModel: AddSourceViewModel,
    showNavigationIcon: Boolean = true,
) {
    LaunchedEffect(Unit) {
        viewModel.navigateToSelectLibraries.collect { onAuthenticated(it) }
    }
    LaunchedEffect(Unit) {
        viewModel.navigateHome.collect { onAutoCompleted() }
    }

    val backend = viewModel.backend
    val isEditing = viewModel.isEditing
    // Every credentialed catalog source drives its copy through its [WebSourceDescriptor]
    // (ADR 0053 Phase 7). WebDAV isn't a browsable catalog — it's an annotation-sync sidecar
    // that happens to share the URL + username + password form shape — so it keeps a small
    // per-screen constant block below rather than a synthetic descriptor.
    val credentialed = backend as? AddSourceBackend.Credentialed
    val descriptor: WebSourceDescriptor? = credentialed?.let {
        WebSourceDescriptors.forType(it.sourceType)
    }
    val descriptorCopy: AddSourceCopy? = credentialed?.let {
        descriptor?.let { d -> localizedAddSourceCopy(d, it.serverType) }
    }
    val title = descriptorCopy?.let { if (isEditing) it.editTitle else it.addTitle }
        ?: stringResource(if (isEditing) Res.string.ui_edit_webdav else Res.string.ui_add_webdav)
    val urlLabel = descriptorCopy?.urlLabel ?: stringResource(Res.string.ui_webdav_url)
    val urlPlaceholder = descriptorCopy?.urlPlaceholder ?: "server.example.com/dav/annotations"
    val submitLabel = descriptorCopy
        ?.let { if (isEditing) it.submitLabelEdit else it.submitLabelAdd }
        ?: stringResource(if (isEditing) DsRes.string.ui_save else Res.string.ui_connect)
    // Fixed-host credentialed sources (O'Reilly) have no user-entered URL: the ViewModel stamps
    // the host and the URL row is suppressed. WebDAV (descriptor == null) and every hasNetworkHost
    // source keep the row.
    val showUrlField = descriptor?.hasNetworkHost != false
    // Kavita authenticates with a single API key: hide the username row, relabel the secret field,
    // and drop the username-required submit gate.
    val usesApiKey = descriptor?.usesApiKey == true

    viewModel.insecureWarning?.let { type ->
        InsecureConnectionDialog(
            type = type,
            onConfirm = viewModel::onInsecureWarningAccepted,
            onDismiss = viewModel::onInsecureWarningDismissed,
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        credentialed?.let {
                            SourceTypeIcon(
                                type = it.sourceType,
                                serverType = it.serverType,
                                size = 28.dp,
                            )
                            Spacer(Modifier.width(12.dp))
                        }
                        Text(title)
                    }
                },
                navigationIcon = {
                    if (showNavigationIcon) {
                        IconButton(onClick = onNavigateBack, modifier = Modifier.testTag(TestTags.NAV_BACK)) {
                            Icon(RiffleIcons.ArrowBack, contentDescription = stringResource(DsRes.string.ui_back))
                        }
                    }
                },
            )
        },
    ) { padding ->
        TabletContentWidthContainer(
            isExpandedWidth = isExpandedWidth,
            modifier = Modifier.fillMaxSize().padding(padding),
        ) {
            // Scrollable so the submit button stays reachable when the software keyboard
            // shrinks the available height (iOS root applies safeDrawingPadding, which
            // includes the IME inset; a fixed-height Column clipped the Connect button).
            val focusManager = LocalFocusManager.current

            // On iOS, pressing Tab on a hardware keyboard injects a '\t' character into the
            // newly-focused field (a Compose Multiplatform / UIKit bridge quirk). Consuming
            // Tab via onPreviewKeyEvent before it reaches the text field's internal buffer is
            // the only reliable fix — stripping '\t' in onValueChange races the UIKit sync.
            fun Modifier.tabAdvancesFocus() = onPreviewKeyEvent { event ->
                if (event.key == Key.Tab && event.type == KeyEventType.KeyDown) {
                    focusManager.moveFocus(FocusDirection.Down)
                    true
                } else {
                    false
                }
            }
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                val helpText = descriptorCopy?.helpText
                    ?: stringResource(Res.string.ui_webdav_add_source_help_text)
                if (helpText.isNotEmpty()) {
                    Text(
                        text = helpText,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                val webdavBanner by viewModel.webdavBanner.collectAsState()
                if (backend == AddSourceBackend.Webdav) {
                    webdavBanner?.let { WebdavStatusCard(it) }
                }
                if (showUrlField) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        var schemeExpanded by remember { mutableStateOf(false) }
                        Box {
                            OutlinedButton(
                                onClick = { schemeExpanded = true },
                                modifier = Modifier.testTag(TestTags.ADD_SOURCE_SCHEME_BUTTON),
                            ) {
                                Text(viewModel.scheme)
                                Icon(RiffleIcons.ArrowDropDown, contentDescription = stringResource(Res.string.ui_choose_scheme))
                            }
                            DropdownMenu(
                                expanded = schemeExpanded,
                                onDismissRequest = { schemeExpanded = false },
                            ) {
                                listOf("https://", "http://").forEach { option ->
                                    DropdownMenuItem(
                                        text = { Text(option) },
                                        onClick = {
                                            viewModel.updateScheme(option)
                                            schemeExpanded = false
                                        },
                                    )
                                }
                            }
                        }
                        Spacer(Modifier.width(8.dp))
                        OutlinedTextField(
                            value = viewModel.host,
                            onValueChange = { viewModel.updateHost(it) },
                            label = { Text(urlLabel) },
                            placeholder = { Text(urlPlaceholder) },
                            modifier = Modifier.weight(1f).testTag(TestTags.ADD_SOURCE_HOST_FIELD).tabAdvancesFocus(),
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Uri,
                                capitalization = KeyboardCapitalization.None,
                                autoCorrectEnabled = false,
                            ),
                            singleLine = true,
                        )
                    }
                }
                val signInOptions = viewModel.signInOptions
                if (signInOptions.password) {
                    if (!usesApiKey) {
                        OutlinedTextField(
                            value = viewModel.username,
                            onValueChange = { viewModel.updateUsername(it) },
                            label = { Text(stringResource(Res.string.ui_username)) },
                            modifier = Modifier.fillMaxWidth().testTag(TestTags.ADD_SOURCE_USERNAME_FIELD).tabAdvancesFocus(),
                            // The iOS keyboard defaults to sentence capitalization + autocorrect, which
                            // silently turns "test" into "Test" and makes valid credentials 401.
                            keyboardOptions = credentialKeyboardOptions,
                            singleLine = true,
                        )
                    }
                    OutlinedTextField(
                        value = viewModel.password,
                        onValueChange = { viewModel.updatePassword(it) },
                        label = { Text(descriptorCopy?.passwordLabel ?: stringResource(Res.string.ui_password)) },
                        modifier = Modifier.fillMaxWidth().testTag(TestTags.ADD_SOURCE_PASSWORD_FIELD).tabAdvancesFocus(),
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = passwordKeyboardOptions,
                        singleLine = true,
                    )
                }
                viewModel.error?.let {
                    Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
                if (viewModel.isLoading) {
                    CircularProgressIndicator(modifier = Modifier.align(Alignment.CenterHorizontally))
                } else if (viewModel.isAwaitingBrowserSignIn) {
                    Text(
                        stringResource(Res.string.ui_browser_sign_in_waiting),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    CircularProgressIndicator(modifier = Modifier.align(Alignment.CenterHorizontally))
                    TextButton(
                        onClick = viewModel::onCancelBrowserSignIn,
                        modifier = Modifier.align(Alignment.CenterHorizontally).testTag(TestTags.ADD_SOURCE_SSO_CANCEL),
                    ) {
                        Text(stringResource(DsRes.string.ui_cancel))
                    }
                } else {
                    if (signInOptions.openId) {
                        Button(
                            onClick = viewModel::onBrowserSignIn,
                            modifier = Modifier.fillMaxWidth().testTag(TestTags.ADD_SOURCE_SSO_BUTTON),
                            enabled = viewModel.host.isNotBlank(),
                        ) {
                            Text(signInOptions.openIdButtonText ?: stringResource(Res.string.ui_sign_in_with_sso))
                        }
                    }
                    if (signInOptions.password) {
                        Button(
                            onClick = viewModel::onConnect,
                            modifier = Modifier.fillMaxWidth().testTag(TestTags.ADD_SOURCE_CONNECT_BUTTON),
                            enabled = (!showUrlField || viewModel.host.isNotBlank()) &&
                                (usesApiKey || viewModel.username.isNotBlank()) &&
                                viewModel.password.isNotBlank(),
                        ) {
                            Text(submitLabel)
                        }
                    }
                    if (isEditing) {
                        OutlinedButton(
                            onClick = viewModel::onRemove,
                            modifier = Modifier.fillMaxWidth().testTag(TestTags.ADD_SOURCE_REMOVE_BUTTON),
                            colors = ButtonDefaults.outlinedButtonColors(
                                contentColor = MaterialTheme.colorScheme.error,
                            ),
                        ) {
                            Text(
                                descriptorCopy?.removeLabel
                                    ?: stringResource(Res.string.ui_disable_sync),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun WebdavStatusCard(banner: WebdavBanner) {
    val (container, content, header, glyph) = when (banner.kind) {
        WebdavBannerKind.Synced -> Quadruple(
            MaterialTheme.colorScheme.surfaceVariant,
            MaterialTheme.colorScheme.onSurfaceVariant,
            stringResource(Res.string.ui_synced_via_webdav),
            RiffleIcons.CheckCircle,
        )
        WebdavBannerKind.Pending -> Quadruple(
            MaterialTheme.colorScheme.tertiaryContainer,
            MaterialTheme.colorScheme.onTertiaryContainer,
            stringResource(Res.string.ui_pending_will_retry_automatically),
            RiffleIcons.Schedule,
        )
        WebdavBannerKind.Error -> Quadruple(
            MaterialTheme.colorScheme.errorContainer,
            MaterialTheme.colorScheme.onErrorContainer,
            stringResource(Res.string.ui_sync_error),
            RiffleIcons.Warning,
        )
    }
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = container),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(glyph, contentDescription = null, tint = content)
                Text(header, style = MaterialTheme.typography.titleMedium, color = content)
            }
            Text(
                "${banner.username}@${banner.host} · ${banner.baseUrl}",
                style = MaterialTheme.typography.bodySmall,
                color = content,
                fontFamily = FontFamily.Monospace,
            )
            Text(
                stringResource(Res.string.ui_last_sync_value, banner.lastSyncRelative),
                style = MaterialTheme.typography.bodySmall,
                color = content,
            )
            banner.prescription?.let {
                Text(it, style = MaterialTheme.typography.bodyMedium, color = content)
            }
        }
    }
}

/** Local quadruple to keep the when expression readable. */
private data class Quadruple<A, B, C, D>(val a: A, val b: B, val c: C, val d: D)

@Composable
private fun InsecureConnectionDialog(
    type: InsecureConnectionType,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val title = when (type) {
        InsecureConnectionType.HTTP -> stringResource(Res.string.ui_insecure_connection)
        InsecureConnectionType.SELF_SIGNED -> stringResource(Res.string.ui_untrusted_certificate)
    }
    val body = when (type) {
        InsecureConnectionType.HTTP -> stringResource(Res.string.ui_insecure_http_description)
        InsecureConnectionType.SELF_SIGNED -> stringResource(Res.string.ui_untrusted_certificate_description)
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(body) },
        confirmButton = {
            TextButton(
                onClick = onConfirm,
                modifier = Modifier.testTag(TestTags.ADD_SOURCE_INSECURE_CONFIRM),
            ) {
                Text(stringResource(Res.string.ui_connect_anyway))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(DsRes.string.ui_cancel)) } },
    )
}
