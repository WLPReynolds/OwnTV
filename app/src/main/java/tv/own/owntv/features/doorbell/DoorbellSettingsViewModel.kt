package tv.own.owntv.features.doorbell

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** What went wrong while signing in or reading the lists, for the page to say in words. */
enum class DoorbellProblem { BAD_ADDRESS, UNREACHABLE, REFUSED, SECOND_STEP, NO_DOORBELL }

data class DoorbellPage(
    val busy: Boolean = false,
    val problem: DoorbellProblem? = null,
    /** Null until read from Home Assistant. */
    val doorbells: List<HaEntity>? = null,
    val cameras: List<HaEntity> = emptyList(),
)

class DoorbellSettingsViewModel(
    private val store: DoorbellStore,
    private val client: HomeAssistantClient,
    private val monitor: DoorbellMonitor,
) : ViewModel() {
    val config: StateFlow<DoorbellConfig> = store.config
    val link: StateFlow<DoorbellLink> = monitor.link

    private val _page = MutableStateFlow(DoorbellPage())
    val page: StateFlow<DoorbellPage> = _page.asStateFlow()

    fun setMode(mode: DoorbellMode) = store.update { it.copy(mode = mode) }
    fun setBannerSeconds(seconds: Int) = store.update { it.copy(bannerSeconds = seconds) }
    fun setCameraSeconds(seconds: Int) = store.update { it.copy(cameraSeconds = seconds) }
    fun setChime(on: Boolean) = store.update { it.copy(chime = on) }
    fun test() = monitor.test()
    fun clearProblem() { _page.value = _page.value.copy(problem = null) }

    fun signIn(typedAddress: String, user: String, password: String, clientName: String, onDone: () -> Unit) {
        val addresses = haAddresses(typedAddress)
        if (addresses.isEmpty()) {
            _page.value = _page.value.copy(problem = DoorbellProblem.BAD_ADDRESS)
            return
        }
        work {
            val session = client.signIn(addresses, user.trim(), password, clientName)
            store.update { it.copy(session = session, doorbellId = "", doorbellName = "", cameraId = "", cameraName = "") }
            onDone()
            readLists(session)
        }
    }

    /** Forgets the sign-in on this device. Its token stays listed in the user's Home Assistant profile until removed there. */
    fun signOut() {
        store.update { it.copy(session = null, doorbellId = "", doorbellName = "", cameraId = "", cameraName = "") }
        _page.value = DoorbellPage()
    }

    fun loadLists() {
        val session = store.config.value.session ?: return
        if (_page.value.doorbells == null) work { readLists(session) }
    }

    private suspend fun readLists(session: HaSession) {
        val all = client.entities(session)
        val doorbells = doorbellsIn(all)
        _page.value = _page.value.copy(
            doorbells = doorbells, cameras = camerasIn(all),
            problem = if (doorbells.isEmpty()) DoorbellProblem.NO_DOORBELL else null,
        )
        // The usual home has one doorbell: nothing to ask.
        if (store.config.value.doorbellId.isEmpty()) doorbells.firstOrNull()?.let(::setDoorbell)
    }

    /** Picks the doorbell, and with it the camera that goes by the same name. */
    fun setDoorbell(doorbell: HaEntity) {
        val camera = cameraFor(doorbell, _page.value.cameras)
        store.update {
            it.copy(
                doorbellId = doorbell.id, doorbellName = doorbell.name,
                cameraId = camera?.id.orEmpty(), cameraName = camera?.name.orEmpty(),
            )
        }
    }

    fun setCamera(camera: HaEntity) = store.update { it.copy(cameraId = camera.id, cameraName = camera.name) }

    private fun work(block: suspend () -> Unit) {
        if (_page.value.busy) return
        _page.value = _page.value.copy(busy = true, problem = null)
        viewModelScope.launch {
            val problem = try {
                block()
                _page.value.problem
            } catch (e: HaFailure) {
                when (e) {
                    is HaFailure.Refused -> DoorbellProblem.REFUSED
                    is HaFailure.NeedsSecondStep -> DoorbellProblem.SECOND_STEP
                    is HaFailure.Unreachable, is HaFailure.Command -> DoorbellProblem.UNREACHABLE
                }
            }
            _page.value = _page.value.copy(busy = false, problem = problem)
        }
    }
}
