package tv.own.owntv.features.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Text
import org.koin.androidx.compose.koinViewModel
import tv.own.owntv.R
import tv.own.owntv.features.doorbell.DoorbellLink
import tv.own.owntv.features.doorbell.DoorbellMode
import tv.own.owntv.features.doorbell.DoorbellProblem
import tv.own.owntv.features.doorbell.DoorbellSettingsViewModel
import tv.own.owntv.ui.components.OwnTVIcon
import tv.own.owntv.ui.stage.StageButton
import tv.own.owntv.ui.stage.StagePopup
import tv.own.owntv.ui.theme.StageColors
import tv.own.owntv.ui.theme.mpx
import tv.own.owntv.ui.theme.stageText

private enum class DoorbellPicker { MODE, BANNER, CAMERA_TIME, DOORBELL, CAMERA }

private val BANNER_SECONDS = listOf(5, 10, 20)
private val CAMERA_SECONDS = listOf(30, 60, 90)

/**
 * Settings › App › Doorbell: what this device does when the doorbell rings, and the Home Assistant sign-in
 * it hears about it through. Every choice here is this device's own (see DoorbellStore).
 */
@Composable
fun DoorbellSettingsScreen(onBack: () -> Unit, modifier: Modifier = Modifier) {
    val vm: DoorbellSettingsViewModel = koinViewModel()
    val config by vm.config.collectAsStateWithLifecycle()
    val link by vm.link.collectAsStateWithLifecycle()
    val page by vm.page.collectAsStateWithLifecycle()
    var picker by remember { mutableStateOf<DoorbellPicker?>(null) }
    var signingIn by remember { mutableStateOf(false) }

    val rowsFocus = remember { FocusRequester() }
    val signInFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { rowsFocus.requestFocus() } }
    LaunchedEffect(config.session) { vm.loadLists() }

    val signedIn = config.session != null
    val rows = if (signedIn) 8 else 6
    StageFullPage(
        parents = listOf(stringResource(R.string.settings_app_group)),
        title = stringResource(R.string.fork_doorbell),
        count = pluralStringResource(R.plurals.settings_setting_count, rows, rows),
        onBack = onBack,
        modifier = modifier,
        rowsFocus = rowsFocus,
    ) {
        DoorbellRow(
            OwnTVIcon.BELL, stringResource(R.string.fork_doorbell_mode), stringResource(R.string.fork_doorbell_mode_help),
            SettingValue.Choice(doorbellModeLabel(config.mode)), DoorbellMode.entries.map { doorbellModeLabel(it) },
        ) { picker = DoorbellPicker.MODE }
        DoorbellRow(
            OwnTVIcon.CLOCK, stringResource(R.string.fork_doorbell_banner_time), stringResource(R.string.fork_doorbell_banner_time_help),
            SettingValue.Choice(secondsLabel(config.bannerSeconds)), BANNER_SECONDS.map { secondsLabel(it) },
        ) { picker = DoorbellPicker.BANNER }
        DoorbellRow(
            OwnTVIcon.VIDEO, stringResource(R.string.fork_doorbell_camera_time), stringResource(R.string.fork_doorbell_camera_time_help),
            SettingValue.Choice(secondsLabel(config.cameraSeconds)), CAMERA_SECONDS.map { secondsLabel(it) },
        ) { picker = DoorbellPicker.CAMERA_TIME }
        DoorbellRow(
            OwnTVIcon.VOLUME_HIGH, stringResource(R.string.fork_doorbell_chime), stringResource(R.string.fork_doorbell_chime_help),
            SettingValue.Switch(config.chime),
        ) { vm.setChime(!config.chime) }

        StageSettingsHeading(stringResource(R.string.fork_doorbell_ha), null)
        DoorbellRow(
            OwnTVIcon.HOME, stringResource(R.string.fork_doorbell_ha), stringResource(R.string.fork_doorbell_ha_help),
            SettingValue.Opens(linkLabel(signedIn, link)), modifier = Modifier.focusRequester(signInFocus),
        ) { vm.clearProblem(); signingIn = true }
        if (signedIn) {
            val none = stringResource(R.string.fork_doorbell_not_chosen)
            val reading = if (page.busy) stringResource(R.string.fork_doorbell_reading) else null
            DoorbellRow(
                OwnTVIcon.BELL, stringResource(R.string.fork_doorbell_which), stringResource(R.string.fork_doorbell_which_help),
                SettingValue.Choice(reading ?: config.doorbellName.ifEmpty { none }),
            ) { if (page.doorbells.isNullOrEmpty()) vm.loadLists() else picker = DoorbellPicker.DOORBELL }
            DoorbellRow(
                OwnTVIcon.VIDEO, stringResource(R.string.fork_doorbell_camera), stringResource(R.string.fork_doorbell_camera_help),
                SettingValue.Choice(reading ?: config.cameraName.ifEmpty { none }),
            ) { if (page.cameras.isEmpty()) vm.loadLists() else picker = DoorbellPicker.CAMERA }
        }
        DoorbellRow(
            OwnTVIcon.PLAY, stringResource(R.string.fork_doorbell_test), stringResource(R.string.fork_doorbell_test_help),
            SettingValue.Action(stringResource(R.string.fork_doorbell_test_now)),
        ) { vm.test() }
        if (!signingIn) page.problem?.let { problem ->
            Text(
                problemText(problem), style = stageText(16, 600), color = StageColors.Warn,
                modifier = Modifier.padding(start = 22.mpx, top = 16.mpx),
            )
        }
    }

    // Dialogs after the page: composition order is paint order.
    when (picker) {
        DoorbellPicker.MODE -> PickerDialog(
            title = stringResource(R.string.fork_doorbell_mode),
            options = DoorbellMode.entries.map { it.name to doorbellModeLabel(it) },
            selected = config.mode.name,
            onSelect = { picked -> vm.setMode(DoorbellMode.valueOf(picked)); picker = null },
            onDismiss = { picker = null },
        )
        DoorbellPicker.BANNER -> SecondsPicker(R.string.fork_doorbell_banner_time, BANNER_SECONDS, config.bannerSeconds, vm::setBannerSeconds) { picker = null }
        DoorbellPicker.CAMERA_TIME -> SecondsPicker(R.string.fork_doorbell_camera_time, CAMERA_SECONDS, config.cameraSeconds, vm::setCameraSeconds) { picker = null }
        DoorbellPicker.DOORBELL -> PickerDialog(
            title = stringResource(R.string.fork_doorbell_which),
            options = page.doorbells.orEmpty().map { it.id to it.name },
            selected = config.doorbellId,
            onSelect = { id -> page.doorbells.orEmpty().firstOrNull { it.id == id }?.let(vm::setDoorbell); picker = null },
            onDismiss = { picker = null },
        )
        DoorbellPicker.CAMERA -> PickerDialog(
            title = stringResource(R.string.fork_doorbell_camera),
            options = page.cameras.map { it.id to it.name },
            selected = config.cameraId,
            onSelect = { id -> page.cameras.firstOrNull { it.id == id }?.let(vm::setCamera); picker = null },
            onDismiss = { picker = null },
        )
        null -> Unit
    }
    if (signingIn) {
        SignInPopup(
            address = config.session?.address.orEmpty(),
            signedIn = signedIn,
            busy = page.busy,
            problem = page.problem,
            onSignIn = { address, user, password, name -> vm.signIn(address, user, password, name) { signingIn = false } },
            onSignOut = { vm.signOut(); signingIn = false },
            onDismiss = { signingIn = false },
        )
        androidx.compose.runtime.DisposableEffect(Unit) { onDispose { runCatching { signInFocus.requestFocus() } } }
    }
}

@Composable
private fun DoorbellRow(
    icon: OwnTVIcon,
    title: String,
    help: String,
    value: SettingValue,
    choices: List<String> = emptyList(),
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    StageSettingRow(
        icon = icon, title = title, desc = help, value = value, onClick = onClick, modifier = modifier,
        help = settingHelp(null, title, help, value, choices = choices, pinnable = false),
    )
}

@Composable
private fun SecondsPicker(titleRes: Int, seconds: List<Int>, chosen: Int, onPick: (Int) -> Unit, onClose: () -> Unit) {
    PickerDialog(
        title = stringResource(titleRes),
        options = seconds.map { it.toString() to secondsLabel(it) },
        selected = chosen.toString(),
        onSelect = { onPick(it.toInt()); onClose() },
        onDismiss = onClose,
    )
}

@Composable
private fun SignInPopup(
    address: String,
    signedIn: Boolean,
    busy: Boolean,
    problem: DoorbellProblem?,
    onSignIn: (address: String, user: String, password: String, clientName: String) -> Unit,
    onSignOut: () -> Unit,
    onDismiss: () -> Unit,
) {
    var typedAddress by remember { mutableStateOf(address) }
    var user by remember { mutableStateOf("") }
    // Held only while this popup is open, and never stored.
    var password by remember { mutableStateOf("") }
    val firstFocus = remember { FocusRequester() }
    val appName = stringResource(R.string.app_name)
    LaunchedEffect(Unit) { kotlinx.coroutines.delay(80); runCatching { firstFocus.requestFocus() } }
    StagePopup(
        onDismiss = onDismiss,
        title = stringResource(R.string.fork_doorbell_sign_in_title),
        body = stringResource(R.string.fork_doorbell_sign_in_body),
        buttons = {
            if (signedIn) StageButton(stringResource(R.string.fork_doorbell_sign_out), onClick = onSignOut, height = 56.mpx, textSize = 19)
            StageButton(stringResource(R.string.common_cancel), onClick = onDismiss, height = 56.mpx, textSize = 19)
            StageButton(
                stringResource(if (busy) R.string.fork_doorbell_signing_in else R.string.fork_doorbell_sign_in),
                onClick = { if (!busy) onSignIn(typedAddress, user, password, appName) }, height = 56.mpx, textSize = 19, tinted = true,
            )
        },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.mpx)) {
            StageFieldRow(
                icon = OwnTVIcon.NETWORK, label = stringResource(R.string.fork_doorbell_address), value = typedAddress,
                onValueChange = { typedAddress = it }, modifier = Modifier.fillMaxWidth().focusRequester(firstFocus),
                placeholder = stringResource(R.string.fork_doorbell_address_example),
                keyboardType = androidx.compose.ui.text.input.KeyboardType.Uri,
            )
            StageFieldRow(
                icon = OwnTVIcon.PERSON, label = stringResource(R.string.fork_doorbell_user), value = user,
                onValueChange = { user = it }, modifier = Modifier.fillMaxWidth(),
            )
            StageFieldRow(
                icon = OwnTVIcon.LOCK, label = stringResource(R.string.fork_doorbell_password), value = password,
                onValueChange = { password = it }, modifier = Modifier.fillMaxWidth(), password = true,
            )
            if (problem != null) Text(problemText(problem), style = stageText(16, 600), color = StageColors.Warn, modifier = Modifier.padding(start = 6.mpx))
        }
    }
}

@Composable
internal fun doorbellModeLabel(mode: DoorbellMode): String = stringResource(
    when (mode) {
        DoorbellMode.OFF -> R.string.common_off
        DoorbellMode.BANNER -> R.string.fork_doorbell_mode_banner
        DoorbellMode.CAMERA -> R.string.fork_doorbell_mode_camera
    },
)

@Composable
private fun secondsLabel(seconds: Int): String = pluralStringResource(R.plurals.settings_nav_hide_after_seconds, seconds, seconds)

@Composable
private fun linkLabel(signedIn: Boolean, link: DoorbellLink): String = stringResource(
    when {
        !signedIn -> R.string.fork_doorbell_link_none
        link == DoorbellLink.CONNECTED -> R.string.fork_doorbell_link_connected
        link == DoorbellLink.CONNECTING -> R.string.fork_doorbell_link_connecting
        link == DoorbellLink.REFUSED -> R.string.fork_doorbell_link_refused
        link == DoorbellLink.UNREACHABLE -> R.string.fork_doorbell_link_unreachable
        else -> R.string.fork_doorbell_link_signed_in
    },
)

@Composable
private fun problemText(problem: DoorbellProblem): String = stringResource(
    when (problem) {
        DoorbellProblem.BAD_ADDRESS -> R.string.fork_doorbell_problem_address
        DoorbellProblem.UNREACHABLE -> R.string.fork_doorbell_problem_unreachable
        DoorbellProblem.REFUSED -> R.string.fork_doorbell_problem_refused
        DoorbellProblem.SECOND_STEP -> R.string.fork_doorbell_problem_second_step
        DoorbellProblem.NO_DOORBELL -> R.string.fork_doorbell_problem_none
    },
)
