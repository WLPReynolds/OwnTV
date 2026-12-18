package tv.own.owntv.features.settings

import androidx.compose.foundation.layout.widthIn
import tv.own.owntv.ui.stage.stageGlass
import tv.own.owntv.ui.theme.stageAccent
import tv.own.owntv.ui.theme.stageText
import tv.own.owntv.ui.theme.StageColors
import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.koin.androidx.compose.koinViewModel
import androidx.tv.material3.Text
import tv.own.owntv.R
import androidx.compose.ui.focus.focusProperties
import tv.own.owntv.ui.components.OwnTVIcon
import tv.own.owntv.ui.theme.mpx
import androidx.compose.ui.focus.onFocusChanged
import tv.own.owntv.core.database.entity.SourceEntity
import tv.own.owntv.core.model.SourceType
import tv.own.owntv.core.sync.SyncCounts
import tv.own.owntv.core.sync.SyncProgressCounts
import tv.own.owntv.core.sync.importProgressDisplay
import tv.own.owntv.core.sync.resyncProgressPercent
import tv.own.owntv.core.sync.work.CatalogSyncState
import tv.own.owntv.ui.components.breakdownText
import tv.own.owntv.ui.components.summaryText
import tv.own.owntv.ui.components.displayText
import tv.own.owntv.ui.components.detailText
import tv.own.owntv.ui.components.primaryText
import tv.own.owntv.ui.components.remainderText
import tv.own.owntv.ui.components.warningText
import tv.own.owntv.core.repository.SourceTestResult
import tv.own.owntv.core.setup.detailLines
import tv.own.owntv.core.setup.headline
import tv.own.owntv.core.settings.PlaylistAutoRefresh
import tv.own.owntv.core.settings.PlaylistRefresh
import tv.own.owntv.features.setup.playlistAutoRefreshLabel
import tv.own.owntv.features.setup.AddSourceChooserScreen
import tv.own.owntv.features.setup.AddSourceScreen
import tv.own.owntv.features.setup.RemoteSetupScreen
import tv.own.owntv.ui.components.OwnTVSpinner

/** List / add / re-sync / delete the active profile's IPTV sources. */
@Composable
fun ManageSourcesScreen(onBack: () -> Unit, modifier: Modifier = Modifier, startOnAdd: Boolean = false) {
    val vm: SettingsViewModel = koinViewModel()
    val allSources by vm.sources.collectAsStateWithLifecycle()
    // Online playlists first, then the home servers: the order the page shows its two groups in.
    val sources = remember(allSources) { allSources.sortedBy { it.type == SourceType.JELLYFIN } }
    val destination = org.koin.compose.koinInject<tv.own.owntv.core.download.DownloadDestination>()
    val webdav by destination.servers.collectAsStateWithLifecycle()
    val locale = androidx.compose.ui.text.intl.Locale.current.platformLocale
    val importState by vm.importState.collectAsStateWithLifecycle()
    val progress by vm.progress.collectAsStateWithLifecycle()
    val playlistAutoRefresh by vm.playlistAutoRefresh.collectAsStateWithLifecycle()
    val defaultId by vm.defaultSourceId.collectAsStateWithLifecycle()
    val sourceExpiry by vm.sourceExpiry.collectAsStateWithLifecycle()
    val sourceTest by vm.sourceTest.collectAsStateWithLifecycle()
    val deletingIds by vm.deletingSourceIds.collectAsStateWithLifecycle()
    val epgSync by vm.epgSync.collectAsStateWithLifecycle()
    val defaultIptvName = stringResource(R.string.setup_default_iptv)
    val defaultPlaylistName = stringResource(R.string.setup_name_default_playlist)
    val defaultPortalName = stringResource(R.string.setup_default_portal)

    var showAdd by remember { mutableStateOf(startOnAdd) }
    // Within "Add source": null = the Remote|Manual chooser, else the chosen path.
    var addMode by remember { mutableStateOf<AddMode?>(null) }
    var editingSource by remember { mutableStateOf<SourceEntity?>(null) }
    // Within "Edit source": the Remote page that edits it from a browser on another device.
    var editRemote by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf<SourceEntity?>(null) }
    var resyncChoice by remember { mutableStateOf<SourceEntity?>(null) }
    // Category / channel lists out to a computer-side editor, and its edits back (see PlaylistLists).
    val listsVm: PlaylistListsViewModel = koinViewModel()
    val listsOutcome by listsVm.outcome.collectAsStateWithLifecycle()
    val listsRemote by listsVm.remoteState.collectAsStateWithLifecycle()
    var listsExportFor by remember { mutableStateOf<SourceEntity?>(null) }
    var listsImportFor by remember { mutableStateOf<SourceEntity?>(null) }
    var nameCleanup by remember { mutableStateOf<SourceEntity?>(null) }
    val skipHiddenSources by vm.skipHiddenCategorySources.collectAsStateWithLifecycle()
    // The satellite playlist's diagnostics switch (the on-screen readout over the player).
    val tunerEngine: tv.own.owntv.player.TunerEngine = org.koin.compose.koinInject()
    val tunerDiag by tunerEngine.diagnostics.collectAsStateWithLifecycle()
    var skipHiddenFor by remember { mutableStateOf<SourceEntity?>(null) }
    val categoriesOnlySources by vm.categoriesOnlySources.collectAsStateWithLifecycle()
    var downloadContentFor by remember { mutableStateOf<SourceEntity?>(null) }
    // Set while the "this will stop playback and take a while" confirmation is on screen.
    var confirmRetest by remember { mutableStateOf<SourceEntity?>(null) }
    val addFocus = remember { FocusRequester() }
    val errorFocus = remember { FocusRequester() }

    // The TV's own satellite tuner. Offered only on a device with a tuner input; reading its channel
    // list needs the runtime permission READ_TV_LISTINGS, asked for here, the first time. Whatever the
    // answer, the add goes ahead: refused, it fails with a sentence saying why.
    val appContext = androidx.compose.ui.platform.LocalContext.current
    val hasTuner = remember { tv.own.owntv.core.tuner.TvTuner.hasTuner(appContext) }
    val satelliteName = stringResource(R.string.fork_satellite_name)
    val tvListingsPermission = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission(),
    ) { _ -> vm.addSatellite(satelliteName) }
    val addSatellite: () -> Unit = {
        if (tv.own.owntv.core.tuner.TvTuner.hasPermission(appContext)) {
            vm.addSatellite(satelliteName)
        } else {
            tvListingsPermission.launch(tv.own.owntv.core.tuner.TvTuner.READ_TV_LISTINGS)
        }
    }

    // Per-row focus restore (mirrors MoviesScreen): track the row the user is acting on so, when
    // edit/re-sync/delete closes, focus lands back inside the list — on the same row if it survived,
    // else the nearest neighbour that slid into its slot, else the first row, else "Add Source".
    var contextId by remember { mutableStateOf<Long?>(null) }
    var contextIndex by remember { mutableIntStateOf(-1) }
    val contextFocus = remember { FocusRequester() }
    val firstRowFocus = remember { FocusRequester() }

    // Whenever the list view is showing (no add form / edit form / delete dialog on top), restore
    // focus inside the list — not on "Add Source" as before, which is what pushed focus out of the
    // menu. contextId/contextFocus decide the specific row; firstRowFocus is the empty-list fallback.
    LaunchedEffect(showAdd, editingSource, confirmDelete) {
        if (showAdd || editingSource != null || confirmDelete != null) return@LaunchedEffect
        kotlinx.coroutines.delay(120)
        val targetId = contextId
        if (targetId != null && sources.any { it.id == targetId }) {
            runCatching { contextFocus.requestFocus() }
        } else if (sources.isNotEmpty()) {
            runCatching { firstRowFocus.requestFocus() }
        } else {
            runCatching { addFocus.requestFocus() }
        }
    }

    // When the row a delete landed on disappears from `sources`, move focus to the nearest surviving
    // neighbour (same index slot, else new last row, else first row) instead of letting focus escape
    // outside the menu.
    LaunchedEffect(sources) {
        val targetId = contextId ?: return@LaunchedEffect
        if (sources.any { it.id == targetId }) return@LaunchedEffect
        withFrameNanos { }
        if (sources.isEmpty()) {
            contextId = null; contextIndex = -1
            runCatching { addFocus.requestFocus() }
            return@LaunchedEffect
        }
        val neighbor = sources.getOrNull(contextIndex.coerceAtLeast(0)) ?: sources.last()
        contextId = neighbor.id
        contextIndex = sources.indexOfFirst { it.id == neighbor.id }
        withFrameNanos { }
        runCatching { contextFocus.requestFocus() }
    }
    // Leaving "Add source" always returns to the Remote|Manual chooser next time (and drops any
    // running Remote listener), so a prior choice never skips the chooser.
    LaunchedEffect(showAdd) { if (!showAdd) { addMode = null; vm.stopRemoteListener() } }
    // A failed import/re-sync swaps the form for an error screen — move focus onto its action button.
    LaunchedEffect(importState) {
        if (importState is SettingsViewModel.ImportState.Failed) {
            kotlinx.coroutines.delay(50); runCatching { errorFocus.requestFocus() }
        }
    }

    BackHandler {
        when {
            showAdd -> { showAdd = false; addMode = null; vm.stopRemoteListener(); vm.cancelImport() }
            editingSource != null && editRemote -> { vm.stopRemoteListener(); editRemote = false }
            editingSource != null -> { editingSource = null; vm.consumeRemotePayload() }
            else -> onBack()
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
        if (editingSource != null && editRemote) {
            val src = editingSource!!
            RemoteSetupScreen(
                state = vm.remoteState.collectAsStateWithLifecycle().value,
                payloads = vm.remotePayloads,
                onStartListener = { port -> vm.startRemoteEditListener(port, src) },
                onStopListener = { vm.stopRemoteListener() },
                // The submission pre-fills the edit form; Save there applies it.
                onPayloadReceived = { editRemote = false },
                onBack = { vm.stopRemoteListener(); editRemote = false },
                modifier = Modifier,
                parents = listOf(stringResource(R.string.settings_playlists), stringResource(R.string.setup_edit_source)),
                note = stringResource(R.string.settings_remote_edit_note),
            )
        } else if (editingSource != null) {
            val src = editingSource!!
            AddSourceScreen(
                initial = src,
                onStartJellyfin = { name, connection -> vm.editJellyfin(src.id, name, connection); editingSource = null },
                onRenameJellyfin = { name -> vm.editJellyfin(src.id, name); editingSource = null },
                initialAutoRefresh = playlistAutoRefresh[src.id] ?: PlaylistRefresh.OFF,
                initialIsDefault = src.id == defaultId,
                onStartXtream = { n, server, u, p, ua, ref, epg, autoRefresh, live, movies, series, isDefault, preferHls, catchupPreferHls, _ ->
                    vm.updateSource(
                        src.id, n, server, u, p, ua, epg, autoRefresh, isDefault, httpReferer = ref,
                        syncLive = live != tv.own.owntv.core.sync.SyncScopeChoice.Off,
                        syncMovies = movies != tv.own.owntv.core.sync.SyncScopeChoice.Off,
                        syncSeries = series != tv.own.owntv.core.sync.SyncScopeChoice.Off,
                        preferHls = preferHls,
                        catchupPreferHls = catchupPreferHls,
                    )
                    editingSource = null
                },
                onStartM3u = { n, url, ua, ref, epg, autoRefresh, isDefault, catchupPreferHls -> vm.updateSource(src.id, n, url, "", "", ua, epg, autoRefresh, isDefault, catchupPreferHls = catchupPreferHls, httpReferer = ref); editingSource = null },
                onStartStalker = { n, url, mac, serialNumber, deviceId, deviceId2, signature, ua, ref, autoRefresh, isDefault, live, movies, series, login, password ->
                    vm.updateSource(
                        src.id, n, url, login, password, ua, "", autoRefresh, isDefault, mac = mac, httpReferer = ref,
                        stalkerSerialNumber = serialNumber, stalkerDeviceId = deviceId,
                        stalkerDeviceId2 = deviceId2, stalkerSignature = signature,
                        syncLive = live != tv.own.owntv.core.sync.SyncScopeChoice.Off,
                        syncMovies = movies != tv.own.owntv.core.sync.SyncScopeChoice.Off,
                        syncSeries = series != tv.own.owntv.core.sync.SyncScopeChoice.Off,
                    )
                    editingSource = null
                },
                remotePayload = vm.remotePayload,
                onRemotePayloadConsumed = { vm.consumeRemotePayload() },
                onEditFromPhone = { editRemote = true },
                onBack = { editingSource = null; vm.consumeRemotePayload() },
                modifier = Modifier,
            )
        } else if (showAdd) {
            when (val s = importState) {
                SettingsViewModel.ImportState.Idle -> when (addMode) {
                    null -> AddSourceChooserScreen(
                        onRemote = { addMode = AddMode.REMOTE },
                        onManual = { addMode = AddMode.MANUAL },
                        onBack = { showAdd = false },
                        onSatellite = if (hasTuner) addSatellite else null,
                        modifier = Modifier,
                    )
                    AddMode.REMOTE -> RemoteSetupScreen(
                        state = vm.remoteState.collectAsStateWithLifecycle().value,
                        payloads = vm.remotePayloads,
                        onStartListener = { port -> vm.startRemoteListener(port) },
                        onStopListener = { vm.stopRemoteListener() },
                        // A remote submission hands off to the pre-filled Manual form.
                        onPayloadReceived = { addMode = AddMode.MANUAL },
                        onBack = { vm.stopRemoteListener(); addMode = null },
                        modifier = Modifier,
                    )
                    AddMode.MANUAL -> AddSourceScreen(
                        offerCategoriesOnly = true,
                        onStartJellyfin = vm::addJellyfin,
                        onStartXtream = { n, server, u, p, ua, ref, epg, autoRefresh, live, movies, series, isDefault, preferHls, catchupPreferHls, categoriesOnly ->
                            vm.addXtream(n.ifBlank { defaultIptvName }, server, u, p, ua, epg, autoRefresh, live, movies, series, isDefault, preferHls, catchupPreferHls, httpReferer = ref, categoriesOnly = categoriesOnly)
                        },
                        onStartM3u = { n, url, ua, ref, epg, autoRefresh, isDefault, catchupPreferHls -> vm.addM3u(n.ifBlank { defaultPlaylistName }, url, ua, epg, autoRefresh, isDefault, httpReferer = ref, catchupPreferHls = catchupPreferHls) },
                        onStartStalker = { n, url, mac, serialNumber, deviceId, deviceId2, signature, ua, ref, autoRefresh, isDefault, live, movies, series, login, password ->
                            vm.addStalker(
                                n.ifBlank { defaultPortalName }, url, mac, serialNumber, deviceId,
                                deviceId2, signature, ua, autoRefresh, isDefault, live, movies, series, httpReferer = ref,
                                login = login, password = password,
                            )
                        },
                        // Submissions from the Remote screen land here pre-filled (type + fields).
                        remotePayload = vm.remotePayload,
                        onRemotePayloadConsumed = { vm.consumeRemotePayload() },
                        // A newly-added playlist can be made default only when others already exist.
                        showDefaultToggle = sources.isNotEmpty(),
                        onBack = { addMode = null },
                        modifier = Modifier,
                        initial = vm.lastFailedSource, // pre-fill on retry — no re-typing after a typo
                    )
                }
                SettingsViewModel.ImportState.Running -> CenterStatus {
                    val display = progress?.importProgressDisplay()
                    OwnTVSpinner(sizeDp = 56)
                    Spacer(Modifier.height(24.mpx))
                    Text(
                        stringResource(R.string.settings_sources_importing),
                        style = stageText(38, 800),
                        color = StageColors.Text,
                    )
                    Spacer(Modifier.height(9.mpx))
                    Text(display?.primaryText() ?: stringResource(R.string.settings_sources_preparing), style = stageText(30, 800), color = stageAccent.accent)
                    Spacer(Modifier.height(6.mpx))
                    Text(display?.detailText() ?: stringResource(R.string.settings_sources_preparing), style = stageText(18, 400), color = StageColors.Muted)
                    Spacer(Modifier.height(30.mpx))
                    tv.own.owntv.ui.stage.StageButton(stringResource(R.string.common_cancel), onClick = { showAdd = false; vm.cancelImport() })
                }
                is SettingsViewModel.ImportState.Success -> {
                    // Semi-auto EPG: ask → sync (with a live count, like the import) → done, before returning.
                    if (epgSync !is EpgSyncUi.Hidden) {
                        EpgSyncDialog(state = epgSync, onSync = vm::syncPendingEpg, onDismiss = vm::dismissPendingEpg)
                    } else if (s.warnings.isNotEmpty() || s.remainder.hasAny) {
                        CenterStatus {
                            Text(stringResource(R.string.settings_sources_import_title), style = stageText(38, 800), color = StageColors.Text)
                            Spacer(Modifier.height(12.mpx))
                            Text(s.counts.summaryText(), style = stageText(18, 400), color = StageColors.Muted)
                            s.warnings.warningText()?.let { warning ->
                                Spacer(Modifier.height(6.mpx))
                                Text(warning, style = stageText(18, 400), color = StageColors.Muted)
                            }
                            s.remainder.remainderText()?.let { remainder ->
                                Spacer(Modifier.height(6.mpx))
                                Text(remainder, style = stageText(18, 400), color = StageColors.Muted)
                            }
                            Spacer(Modifier.height(30.mpx))
                            tv.own.owntv.ui.stage.StageButton(stringResource(R.string.common_done), onClick = { showAdd = false; vm.resetImport() }, tinted = true)
                        }
                    } else {
                        LaunchedEffect(Unit) { showAdd = false; vm.resetImport() }
                    }
                }
                is SettingsViewModel.ImportState.Failed -> CenterStatus {
                    Text(stringResource(R.string.settings_sources_import_failed), style = stageText(38, 800), color = StageColors.Text)
                    Spacer(Modifier.height(12.mpx))
                    Text(s.failure.displayText(), style = stageText(18, 400), color = StageColors.Muted)
                    Spacer(Modifier.height(30.mpx))
                    Row(horizontalArrangement = Arrangement.spacedBy(14.mpx)) {
                        tv.own.owntv.ui.stage.StageButton(stringResource(R.string.common_back), onClick = { showAdd = false; vm.resetImport() })
                        tv.own.owntv.ui.stage.StageButton(stringResource(R.string.settings_sources_try_again), onClick = { vm.resetImport() }, modifier = Modifier.focusRequester(errorFocus), tinted = true)
                    }
                }
            }
        } else {
            // The playlists as rows; the focused one's Edit / Info / Re-sync / Delete in the panel.
            val actionsFocus = remember { FocusRequester() }
            StageFullPage(
                parents = listOf(stringResource(R.string.settings_group_sources)),
                title = stringResource(R.string.settings_playlists),
                count = "",
                onBack = onBack,
                handleBack = false,
                toolbar = {
                    tv.own.owntv.ui.stage.StageTool(
                        stringResource(R.string.settings_sources_add), onClick = { showAdd = true },
                        icon = tv.own.owntv.ui.components.OwnTVIcon.ADD, boxed = true,
                        modifier = Modifier.focusRequester(addFocus),
                    )
                    tv.own.owntv.ui.stage.StageTool(
                        stringResource(R.string.settings_sources_add_webdav), onClick = { destination.addServer() },
                        icon = tv.own.owntv.ui.components.OwnTVIcon.NETWORK, boxed = true,
                    )
                },
            ) {
                if (sources.isEmpty() && webdav.isEmpty()) StageSettingsNote(stringResource(R.string.settings_sources_empty), null)
                val homeLabel = stringResource(R.string.settings_sources_home).uppercase(locale)
                sources.forEachIndexed { index, source ->
                    val home = source.type == SourceType.JELLYFIN
                    if (index == 0 && !home) tv.own.owntv.ui.stage.StageGroupLabel(stringResource(R.string.settings_sources_online).uppercase(locale))
                    if (home && sources.getOrNull(index - 1)?.type != SourceType.JELLYFIN) tv.own.owntv.ui.stage.StageGroupLabel(homeLabel)
                    val isDefault = source.id == defaultId
                    val counts by remember(source.id) { vm.contentCounts(source.id) }.collectAsStateWithLifecycle(null)
                    val syncState by remember(source.id) { vm.syncState(source.id) }.collectAsStateWithLifecycle(CatalogSyncState.Idle)
                    val rowFocus = when {
                        source.id == contextId -> contextFocus
                        index == 0 -> firstRowFocus
                        else -> null
                    }
                    SourceRow(
                        source = source,
                        autoRefresh = playlistAutoRefresh[source.id] ?: PlaylistRefresh.OFF,
                        isDefault = isDefault,
                        expiry = sourceExpiry[source.id],
                        counts = counts,
                        syncState = syncState,
                        isDeleting = source.id in deletingIds,
                        rowFocus = rowFocus,
                        actionsFocus = actionsFocus,
                        keepPanel = source.id == contextId,
                        onFocused = { contextId = source.id; contextIndex = index },
                        onEdit = { contextId = source.id; contextIndex = index; editingSource = source },
                        onTest = { contextId = source.id; contextIndex = index; vm.testSource(source) },
                        onResync = { contextId = source.id; contextIndex = index; resyncChoice = source },
                        onCleanNames = { contextId = source.id; contextIndex = index; nameCleanup = source },
                        skipHidden = if (source.type == SourceType.XTREAM) source.id in skipHiddenSources else null,
                        satelliteDiag = if (source.type == SourceType.TUNER) tunerDiag else null,
                        onSatelliteDiag = { tunerEngine.setDiagnostics(!tunerDiag) },
                        onSkipHidden = { contextId = source.id; contextIndex = index; skipHiddenFor = source },
                        categoriesOnly = source.type == SourceType.XTREAM && source.id in categoriesOnlySources,
                        onDownloadContent = { contextId = source.id; contextIndex = index; downloadContentFor = source },
                        onExportLists = { contextId = source.id; contextIndex = index; listsExportFor = source; listsVm.startExport(source) },
                        onImportLists = { contextId = source.id; contextIndex = index; listsImportFor = source },
                        onSignOut = { vm.signOutJellyfin(source.id) },
                        onCancelSync = { contextId = source.id; contextIndex = index; vm.cancelResync(source) },
                        onDelete = { contextId = source.id; contextIndex = index; confirmDelete = source },
                    )
                }
                // WebDAV servers: the same list as Downloads › Download servers, edited in the same form.
                if (webdav.isNotEmpty() && sources.none { it.type == SourceType.JELLYFIN }) tv.own.owntv.ui.stage.StageGroupLabel(homeLabel)
                webdav.forEach { server ->
                    StageSettingRow(
                        icon = OwnTVIcon.NETWORK,
                        title = server.title,
                        desc = listOfNotNull(stringResource(R.string.setup_webdav), server.root.substringAfter("://").takeIf { it != server.title },
                            stringResource(R.string.settings_sources_webdav_use)).joinToString(stringResource(R.string.settings_sources_details_separator)),
                        value = SettingValue.Action(stringResource(R.string.common_edit)),
                        onClick = { destination.edit(server) },
                    )
                }
            }
        }

        listsExportFor?.let { _ ->
            Box(Modifier.fillMaxSize().background(tv.own.owntv.ui.theme.LocalStagePalette.current.page)) {
                RemoteBackupExportScreen(
                    state = listsRemote,
                    preparing = listsOutcome == PlaylistListsViewModel.Outcome.Preparing,
                    onStop = { listsVm.stop() },
                    onBack = { listsVm.stop(); listsExportFor = null },
                    title = stringResource(R.string.fork_lists_export_title),
                    description = stringResource(R.string.fork_lists_export_body),
                )
            }
        }
        listsImportFor?.let { src ->
            Box(Modifier.fillMaxSize().background(tv.own.owntv.ui.theme.LocalStagePalette.current.page)) {
                RemoteBackupRestoreScreen(
                    state = listsRemote,
                    backups = listsVm.remoteFiles,
                    onStart = { listsVm.startImport() },
                    onStop = { listsVm.stop() },
                    onBackupReceived = { file -> listsImportFor = null; listsVm.stop(); listsVm.importFile(src, file) },
                    onBack = { listsVm.stop(); listsImportFor = null },
                    title = stringResource(R.string.fork_lists_import_title),
                    description = stringResource(R.string.fork_lists_import_body),
                )
            }
        }
        val listsMessage: Pair<String, String>? = when (val o = listsOutcome) {
            is PlaylistListsViewModel.Outcome.Imported -> stringResource(R.string.fork_lists_done_title) to
                stringResource(R.string.fork_lists_done_body, o.hiddenCategories, o.hiddenItems, o.renamed, o.reordered)
            PlaylistListsViewModel.Outcome.NotAnEditsFile -> stringResource(R.string.fork_lists_bad_title) to stringResource(R.string.fork_lists_bad_body)
            PlaylistListsViewModel.Outcome.ImportFailed -> stringResource(R.string.fork_lists_failed_title) to stringResource(R.string.fork_lists_failed_body)
            is PlaylistListsViewModel.Outcome.ExportFailed -> stringResource(R.string.fork_lists_failed_title) to stringResource(R.string.fork_lists_export_failed_body, o.detail)
            else -> null
        }
        listsMessage?.let { (title, body) ->
            ListsMessagePopup(title, body, onOk = { listsVm.clearOutcome(); listsExportFor = null })
        }

        nameCleanup?.let { src -> ChannelNameCleanupHost(src, onNeedsResync = { vm.resync(it) }, onDismiss = { nameCleanup = null }) }

        // "Don't download hidden categories": what it does, then switched and refreshed on confirm.
        skipHiddenFor?.let { src ->
            val on = src.id in skipHiddenSources
            ConfirmDialog(
                title = stringResource(if (on) R.string.fork_skip_hidden_off_title else R.string.fork_skip_hidden_on_title),
                message = stringResource(if (on) R.string.fork_skip_hidden_off_message else R.string.fork_skip_hidden_on_message, src.name),
                onConfirm = { vm.setSkipHiddenCategories(src, !on); skipHiddenFor = null },
                onDismiss = { skipHiddenFor = null },
                confirmLabel = R.string.fork_skip_hidden_confirm,
            )
        }

        // "Categories only": the lists were edited first; now the content of what is kept downloads.
        downloadContentFor?.let { src ->
            ConfirmDialog(
                title = stringResource(R.string.fork_download_content_title),
                message = stringResource(R.string.fork_download_content_message, src.name),
                onConfirm = { vm.downloadContentNow(src); downloadContentFor = null },
                onDismiss = { downloadContentFor = null },
                confirmLabel = R.string.fork_skip_hidden_confirm,
            )
        }

        resyncChoice?.let { src ->
            ResyncChoiceDialog(
                sourceName = src.name,
                onNormal = { vm.resync(src); resyncChoice = null },
                onClean = { vm.resync(src, clean = true); resyncChoice = null },
                onDismiss = { resyncChoice = null },
            )
        }

        sourceTest?.let { state ->
            // Only for a playlist that exists; the measurement and the switch are stored against its row.
            val src = sources.firstOrNull { it.name == state.sourceName }
            SourceTestDialog(
                state = state,
                onDismiss = { vm.dismissSourceTest() },
                onRetest = src?.let { { confirmRetest = it } },
                onSkip = { vm.skipConnectionMeasurement() },
                ignoreLimit = src?.ignoreConnectionLimit,
                onToggleIgnoreLimit = { src?.let { vm.setIgnoreConnectionLimit(it, !it.ignoreConnectionLimit) } },
            )
        }

        // Measuring opens real streams, so the user is told plainly that playback stops and that it
        // is slow, and gets to say no. Same shape as the delete confirmation beneath it.
        confirmRetest?.let { src ->
            ConfirmDialog(
                title = stringResource(R.string.settings_sources_probe_title),
                message = stringResource(R.string.settings_sources_probe_warning),
                onConfirm = { confirmRetest = null; vm.retestSource(src) },
                onDismiss = { confirmRetest = null },
                confirmLabel = R.string.settings_sources_retest,
            )
        }

        confirmDelete?.let { src ->
            ConfirmDialog(
                title = stringResource(R.string.settings_sources_delete_title, src.name),
                message = stringResource(R.string.settings_sources_delete_message),
                onConfirm = { vm.delete(src); confirmDelete = null },
                onDismiss = { confirmDelete = null },
            )
        }
    }
}

@Composable
private fun SourceRow(
    source: SourceEntity,
    autoRefresh: PlaylistRefresh,
    isDefault: Boolean,
    expiry: String?,
    counts: SyncCounts?,
    syncState: CatalogSyncState,
    isDeleting: Boolean,
    rowFocus: FocusRequester?,
    actionsFocus: FocusRequester,
    keepPanel: Boolean,
    onFocused: () -> Unit,
    onEdit: () -> Unit,
    onTest: () -> Unit,
    onResync: () -> Unit,
    onCleanNames: () -> Unit,
    /** Xtream only: whether hidden categories are left out of a refresh (null: not offered). */
    skipHidden: Boolean?,
    onSkipHidden: () -> Unit,
    /** Satellite only: whether the diagnostics readout is on (null: not offered). */
    satelliteDiag: Boolean? = null,
    onSatelliteDiag: () -> Unit = {},
    /** Still downloading the category lists only: offer "Download content now" first. */
    categoriesOnly: Boolean,
    onDownloadContent: () -> Unit,
    onExportLists: () -> Unit,
    onImportLists: () -> Unit,
    onSignOut: () -> Unit,
    onCancelSync: () -> Unit,
    onDelete: () -> Unit,
) {
    val activeSync = syncState as? CatalogSyncState.Syncing
    val activeCounts = activeSync?.countsLabel(source.type, counts)
    val typeName = when (source.type) {
        // The TV's own tuner: its "address" is a TV input id, which means nothing to read.
        SourceType.TUNER -> stringResource(R.string.fork_satellite_type)
        else -> stringResource(
            when (source.type) {
                SourceType.XTREAM -> R.string.settings_sources_type_xtream
                SourceType.M3U -> R.string.settings_sources_type_m3u
                SourceType.STALKER -> R.string.settings_sources_type_stalker
                SourceType.JELLYFIN -> R.string.setup_jellyfin
                else -> R.string.settings_sources_backup
            },
            source.url,
        )
    }
    val visibleCounts = if (activeSync == null) counts?.breakdownText() else activeCounts?.displayText()
    val sep = stringResource(R.string.settings_sources_details_separator)
    // The row's line: counts, refresh and expiry; the URL itself goes to the panel.
    val line = buildList {
        if (!visibleCounts.isNullOrBlank()) add(visibleCounts)
        else if (activeSync != null) add(stringResource(R.string.settings_sources_preparing_detail))
        if (autoRefresh.mode != PlaylistAutoRefresh.OFF) add(stringResource(R.string.settings_sources_auto_refresh, playlistAutoRefreshLabel(autoRefresh)))
        if (!expiry.isNullOrBlank()) add(stringResource(R.string.settings_sources_expiry, expiry))
    }.joinToString(sep)
    val status = when {
        isDeleting -> stringResource(R.string.settings_sources_deleting)
        activeSync != null -> resyncProgressPercent(activeSync.baseItemCount, activeSync.progressProcessed)
            ?.let { stringResource(R.string.sync_progress_percent, it) } ?: stringResource(R.string.sync_progress_syncing)
        isDefault -> stringResource(R.string.settings_sources_default)
        else -> null
    }
    val back = rowFocus ?: remember { FocusRequester() }
    val actions = if (isDeleting) emptyList() else listOfNotNull(
        // Re-sync first, the action used most, as on the phone. A stray press only opens its choice dialog.
        StageAction(
            OwnTVIcon.REFRESH,
            stringResource(if (syncState.isActive) R.string.settings_sources_cancel else R.string.settings_sources_resync),
            if (syncState.isActive) onCancelSync else onResync,
        ),
        // The satellite playlist has nothing to edit (no address, no login): no Edit.
        if (source.type == SourceType.TUNER) null else StageAction(OwnTVIcon.PENCIL, stringResource(if (source.type == SourceType.JELLYFIN && source.password == null) R.string.jellyfin_sign_in else R.string.settings_sources_edit), onEdit),
        // "Info", not "Test": the expensive measurement lives behind Re-test inside the popup.
        StageAction(OwnTVIcon.INFO, stringResource(R.string.settings_sources_info), onTest),
        if (source.type != SourceType.JELLYFIN) StageAction(OwnTVIcon.SPARKLE, stringResource(R.string.settings_sources_clean_names), onCleanNames) else null,
        // The fork's playlist actions (Xtream): content after a categories-only add, hidden categories
        // left out of a refresh, and the category/channel lists out to the computer editor and back.
        if (categoriesOnly) StageAction(OwnTVIcon.DOWNLOADS, stringResource(R.string.fork_download_content_action), onDownloadContent) else null,
        skipHidden?.let { skip ->
            StageAction(
                OwnTVIcon.EYE_OFF,
                stringResource(if (skip) R.string.fork_skip_hidden_action_on else R.string.fork_skip_hidden_action_off),
                onSkipHidden,
            )
        },
        satelliteDiag?.let { on ->
            StageAction(
                OwnTVIcon.INFO,
                stringResource(if (on) R.string.fork_satellite_diag_on else R.string.fork_satellite_diag_off),
                onSatelliteDiag,
            )
        },
        if (source.type != SourceType.JELLYFIN) StageAction(OwnTVIcon.SEND, stringResource(R.string.fork_lists_export), onExportLists) else null,
        if (source.type != SourceType.JELLYFIN) StageAction(OwnTVIcon.BACKUP, stringResource(R.string.fork_lists_import), onImportLists) else null,
        if (source.type == SourceType.JELLYFIN && source.password != null) StageAction(OwnTVIcon.CLOSE, stringResource(R.string.jellyfin_sign_out), onSignOut) else null,
        StageAction(OwnTVIcon.TRASH, stringResource(R.string.settings_sources_delete), onDelete, danger = true),
    )
    StageSettingRow(
        icon = OwnTVIcon.PLAYLIST,
        title = source.name,
        desc = line.ifBlank { typeName },
        value = status?.let { SettingValue.Action(it) },
        onClick = { runCatching { actionsFocus.requestFocus() } },
        keepPanel = keepPanel,
        help = SettingHelp(
            title = source.name,
            // The address on one line, the counts on the next.
            text = listOfNotNull(typeName, visibleCounts).joinToString("\n"),
            hints = listOf(
                "▶" to stringResource(R.string.settings_key_actions),
                stringResource(R.string.common_back) to stringResource(R.string.common_nav_settings),
            ),
            extra = {
                if (isDeleting) {
                    Text(
                        stringResource(R.string.settings_sources_removing_detail),
                        style = tv.own.owntv.ui.theme.stageText(16, 500), color = tv.own.owntv.ui.theme.StageColors.Muted,
                        modifier = Modifier.padding(top = 14.mpx),
                    )
                } else {
                    StageActionColumn(actions, back, actionsFocus)
                }
            },
        ),
        modifier = Modifier
            .focusRequester(back)
            .focusProperties { right = actionsFocus }
            .onFocusChanged { if (it.isFocused) onFocused() },
    )
}

private fun CatalogSyncState.Syncing.countsLabel(sourceType: SourceType, stored: SyncCounts?): tv.own.owntv.core.sync.SyncProgressCounts? {
    fun visibleCount(active: Boolean, processed: Int, storedCount: Int): Int =
        if (active) processed else storedCount

    val live = visibleCount(liveActive, liveProcessed, stored?.channels ?: 0)
    val movies = visibleCount(moviesActive, moviesProcessed, stored?.movies ?: 0)
    val series = visibleCount(seriesActive, seriesProcessed, stored?.series ?: 0)
    val counts = when (sourceType) {
        SourceType.M3U, SourceType.TUNER -> SyncProgressCounts(
            live = live,
            movies = 0,
            series = 0,
            liveActive = true,
            moviesActive = false,
            seriesActive = false,
        )
        SourceType.XTREAM, SourceType.JELLYFIN -> SyncProgressCounts(
            live = live,
            movies = movies,
            series = series,
            liveActive = liveActive || live > 0,
            moviesActive = moviesActive || movies > 0,
            seriesActive = seriesActive || series > 0,
        )
        SourceType.LOCAL_BACKUP -> SyncProgressCounts(
            live = 0,
            movies = 0,
            series = 0,
            liveActive = false,
            moviesActive = false,
            seriesActive = false,
        )
        // Stalker: LIVE + VOD/series all populate.
        SourceType.STALKER -> SyncProgressCounts(
            live = live,
            movies = movies,
            series = series,
            liveActive = liveActive || live > 0,
            moviesActive = moviesActive || movies > 0,
            seriesActive = seriesActive || series > 0,
        )
    }
    return counts.takeIf { it.hasItems }
}

@Composable
private fun CenterStatus(content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    Box(Modifier.padding(top = tv.own.owntv.features.shell.components.StageContentTop).fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(
            Modifier.widthIn(max = 1000.mpx).stageGlass(30.mpx).padding(horizontal = 60.mpx, vertical = 48.mpx),
            horizontalAlignment = Alignment.CenterHorizontally,
            content = content,
        )
    }
}

@Composable
internal fun ConfirmDialog(
    title: String,
    message: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    /**
     * What the confirming button says. Defaults to Delete because every caller was a deletion when
     * this was written — which is exactly how the connection-measurement confirmation ended up
     * offering "Delete", a word with nothing to do with what it would have done.
     */
    @StringRes confirmLabel: Int = R.string.common_delete,
) {
    // Focus starts on Cancel: a mis-press must not delete anything.
    tv.own.owntv.ui.stage.StageConfirm(
        title = title, body = message, confirm = stringResource(confirmLabel),
        onConfirm = onConfirm, onCancel = onDismiss, focusCancel = true, modifier = modifier,
    )
}

/** How the user chose to add a source: fill it from another device (Remote) or type it here (Manual). */
private enum class AddMode { REMOTE, MANUAL }

/**
 * Result of the row's "Test" button: is the server reachable, is the subscription still good, and how
 * many of the account's connections are in use right now.
 *
 * The provider's own status word is shown verbatim rather than translated — panels invent their own
 * vocabulary there, and a wrong translation of "Banned" would be worse than the English original.
 */
@Composable
internal fun SourceTestDialog(
    state: SourceTestUi,
    onDismiss: () -> Unit,
    /** Null hides Re-test — the add form has no saved playlist to measure yet. */
    onRetest: (() -> Unit)? = null,
    /** Abandon a measurement in progress. Falls back to simply closing when not supplied. */
    onSkip: (() -> Unit)? = null,
    /** The playlist's "Ignore connection limit"; null hides the button (no saved playlist). */
    ignoreLimit: Boolean? = null,
    onToggleIgnoreLimit: () -> Unit = {},
) {
    val focus = remember { FocusRequester() }
    // Keyed on *which* button carries the requester, not on first composition: while measuring it is
    // Skip, then OK replaces it — a one-shot request left focus on a node that no longer existed, so
    // the finished dialog could not be dismissed. A frame is waited for so the replacement exists.
    val measuring = state is SourceTestUi.Measuring
    LaunchedEffect(measuring) {
        withFrameNanos { }
        kotlinx.coroutines.delay(60)
        runCatching { focus.requestFocus() }
    }
    tv.own.owntv.ui.stage.StagePopup(
        onDismiss = onDismiss,
        title = stringResource(R.string.settings_sources_test_title),
        body = state.sourceName,
        buttons = {
            // Only once the quick check has finished: a measurement on top of a running request would
            // race it for the same connection.
            if (onRetest != null && state is SourceTestUi.Done) {
                tv.own.owntv.ui.stage.StageButton(stringResource(R.string.settings_sources_retest), onClick = onRetest, height = 56.mpx, textSize = 19)
            }
            // Beside Re-test: for a provider that allows more than it says, when measuring cannot show it.
            if (ignoreLimit != null && state is SourceTestUi.Done) {
                tv.own.owntv.ui.stage.StageButton(
                    stringResource(R.string.settings_sources_ignore_limit),
                    onClick = onToggleIgnoreLimit,
                    trailing = stringResource(if (ignoreLimit) R.string.common_on else R.string.common_off),
                    height = 56.mpx, textSize = 19,
                )
            }
            // While measuring, the only honest button abandons it: OK would suggest the answer is in.
            if (state is SourceTestUi.Measuring) {
                tv.own.owntv.ui.stage.StageButton(stringResource(R.string.settings_sources_probe_skip), onClick = onSkip ?: onDismiss, height = 56.mpx, textSize = 19, tinted = true, modifier = Modifier.focusRequester(focus))
            } else {
                tv.own.owntv.ui.stage.StageButton(stringResource(R.string.common_ok), onClick = onDismiss, height = 56.mpx, textSize = 19, tinted = true, modifier = Modifier.focusRequester(focus))
            }
        },
    ) {
        val line = tv.own.owntv.ui.theme.stageText(18, 500)
        when (state) {
            is SourceTestUi.Running -> Row(verticalAlignment = Alignment.CenterVertically) {
                OwnTVSpinner(sizeDp = 22)
                Spacer(Modifier.width(16.mpx))
                Text(stringResource(R.string.setup_testing), style = line, color = tv.own.owntv.ui.theme.StageColors.Muted)
            }
            // Slow by nature, so it says which stream it is on rather than looking like a hang.
            is SourceTestUi.Measuring -> Row(verticalAlignment = Alignment.CenterVertically) {
                OwnTVSpinner(sizeDp = 22)
                Spacer(Modifier.width(16.mpx))
                Text(stringResource(R.string.settings_sources_probe_running, state.progress.stream, state.progress.maxStreams), style = line, color = tv.own.owntv.ui.theme.StageColors.Muted)
            }
            is SourceTestUi.Done -> Column(verticalArrangement = Arrangement.spacedBy(8.mpx)) {
                SourceTestReport(state.result, state.limit)
                if (ignoreLimit == true) {
                    Text(stringResource(R.string.settings_sources_ignore_limit_on), style = tv.own.owntv.ui.theme.stageText(17, 500), color = tv.own.owntv.ui.theme.StageColors.Muted)
                }
            }
        }
    }
}

@Composable
private fun SourceTestReport(result: SourceTestResult, limit: tv.own.owntv.core.live.ConnectionLimit?) {
    val res = LocalResources.current
    Column(verticalArrangement = Arrangement.spacedBy(8.mpx)) {
        Text(
            result.headline(res), style = tv.own.owntv.ui.theme.stageText(20, 700),
            color = if (result is SourceTestResult.Ok) tv.own.owntv.ui.theme.StageColors.Ok else tv.own.owntv.ui.theme.StageColors.Danger,
        )
        result.detailLines(res, limit).forEach {
            Text(it, style = tv.own.owntv.ui.theme.stageText(17, 500), color = tv.own.owntv.ui.theme.StageColors.Muted)
        }
    }
}

/** The result of an Import edits / Export lists step: one message and an OK. */
@Composable
private fun ListsMessagePopup(title: String, body: String, onOk: () -> Unit) {
    val okFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { kotlinx.coroutines.delay(60); runCatching { okFocus.requestFocus() } }
    tv.own.owntv.ui.stage.StagePopup(
        onDismiss = onOk,
        title = title,
        body = body,
        buttons = {
            tv.own.owntv.ui.stage.StageButton(
                stringResource(R.string.common_ok), onClick = onOk, height = 56.mpx, textSize = 19, tinted = true,
                modifier = Modifier.focusRequester(okFocus),
            )
        },
    )
}
