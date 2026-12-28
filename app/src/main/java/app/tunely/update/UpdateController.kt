package app.tunely.update

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File

sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data class UpToDate(val remote: Updater.Remote) : UpdateState
    data class Available(val remote: Updater.Remote) : UpdateState
    data class Downloading(val remote: Updater.Remote, val progress: Float) : UpdateState
    data class Ready(val remote: Updater.Remote, val apk: File) : UpdateState
    data class Failed(val message: String, val remote: Updater.Remote? = null) : UpdateState
}

/** The new version that can be downloaded or installed, or is on its way. */
val UpdateState.newer: Updater.Remote?
    get() = when (this) {
        is UpdateState.Available -> remote
        is UpdateState.Downloading -> remote
        is UpdateState.Ready -> remote
        is UpdateState.Failed -> remote
        UpdateState.Idle, UpdateState.Checking, is UpdateState.UpToDate -> null
    }

/** Lives outside the screen so a download keeps going when Settings is closed or the phone rotates. */
object UpdateController {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _state = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val state: StateFlow<UpdateState> = _state.asStateFlow()
    private var job: Job? = null

    private val busy get() = _state.value is UpdateState.Checking || _state.value is UpdateState.Downloading

    /** With [quiet], a look that fails is no news. */
    fun check(quiet: Boolean = false) {
        if (busy) return
        job = scope.launch {
            _state.value = UpdateState.Checking
            _state.value = runCatching { Updater.fetchLatest() }.fold(
                onSuccess = { if (Updater.isNewer(it)) UpdateState.Available(it) else UpdateState.UpToDate(it) },
                onFailure = { if (quiet) UpdateState.Idle else UpdateState.Failed(it.message ?: "Couldn't reach GitHub") },
            )
        }
    }

    /** [remote] was seen on GitHub by [UpdateNotice]. Not over a download, or one that waits to be installed. */
    fun found(remote: Updater.Remote) {
        if (Updater.isNewer(remote)) _state.update {
            if (it is UpdateState.Checking || it is UpdateState.Downloading || it is UpdateState.Ready) it else UpdateState.Available(remote)
        }
    }

    /** Checks once per app run, when Tunely or its Settings open. */
    fun checkIfIdle(quiet: Boolean = false) {
        if (_state.value == UpdateState.Idle) check(quiet)
    }

    fun download(ctx: Context, remote: Updater.Remote) {
        if (busy) return
        val app = ctx.applicationContext
        job = scope.launch {
            _state.value = UpdateState.Downloading(remote, 0f)
            runCatching {
                Updater.download(app) { p -> _state.value = UpdateState.Downloading(remote, p) }
            }.fold(
                onSuccess = { apk ->
                    _state.value = UpdateState.Ready(remote, apk)
                    install(app)
                },
                onFailure = { _state.value = UpdateState.Failed(it.message ?: "Download failed", remote) },
            )
        }
    }

    /** Opens the system installer, or the "install unknown apps" switch the first time. */
    fun install(ctx: Context) {
        val ready = _state.value as? UpdateState.Ready ?: return
        if (!Updater.canInstall(ctx)) {
            Updater.openInstallPermission(ctx)
            return
        }
        runCatching { Updater.install(ctx, ready.apk) }
            .onFailure { _state.value = UpdateState.Failed(it.message ?: "Couldn't open the installer", ready.remote) }
    }
}
