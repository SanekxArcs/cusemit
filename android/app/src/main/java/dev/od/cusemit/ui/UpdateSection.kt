package dev.od.cusemit.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.od.cusemit.BuildConfig
import dev.od.cusemit.update.Release
import dev.od.cusemit.update.Updater
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

private sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data object UpToDate : UpdateState
    class Available(val release: Release, val hint: String = "") : UpdateState
    class Downloading(val release: Release, val progress: Float) : UpdateState
    class Installing(val release: Release) : UpdateState
    class Failed(val message: String) : UpdateState
}

/** About → Updates: finds, downloads and installs a new version from GitHub Releases. */
@Composable
fun UpdateSection() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var state by remember { mutableStateOf<UpdateState>(UpdateState.Idle) }
    var job by remember { mutableStateOf<Job?>(null) }

    fun check() {
        job = scope.launch {
            state = UpdateState.Checking
            state = try {
                Updater.check()?.let { UpdateState.Available(it) } ?: UpdateState.UpToDate
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (failure: Exception) {
                UpdateState.Failed(failure.message ?: "Could not reach GitHub. Check your connection.")
            }
        }
    }

    fun update(release: Release) {
        if (!Updater.canInstall(context)) {
            state = UpdateState.Available(release, "Allow “Install unknown apps” for Cusemit, then come back and tap Update again.")
            Updater.openInstallPermission(context)
            return
        }
        job = scope.launch {
            try {
                state = UpdateState.Downloading(release, 0f)
                val apk = Updater.download(context, release) { state = UpdateState.Downloading(release, it) }
                state = UpdateState.Installing(release)
                Updater.install(context, apk)
            } catch (cancel: CancellationException) {
                state = UpdateState.Available(release)
                throw cancel
            } catch (failure: Exception) {
                state = UpdateState.Failed(failure.message ?: "The download failed. Try again.")
            }
        }
    }

    Section("Updates", "New versions come from Cusemit's GitHub releases. Your settings stay as they are.") {
        when (val current = state) {
            UpdateState.Idle -> Note("You have version ${BuildConfig.VERSION_NAME}.")
            UpdateState.Checking -> Note("Checking for updates…")
            UpdateState.UpToDate -> Note("Version ${BuildConfig.VERSION_NAME} is the latest.", C.Primary)
            is UpdateState.Failed -> Note(current.message, C.Danger)
            is UpdateState.Available -> {
                T("Version ${current.release.version} is available", weight = FontWeight.SemiBold)
                Note("You have ${BuildConfig.VERSION_NAME}.")
                if (current.release.notes.isNotBlank()) Note(current.release.notes.take(1200))
                if (current.hint.isNotEmpty()) Note(current.hint, C.Primary)
            }
            is UpdateState.Downloading -> {
                Note("Downloading version ${current.release.version}… ${(current.progress * 100).toInt()}%")
                ProgressBar(current.progress)
            }
            is UpdateState.Installing -> Note("Confirm the update in the Android dialog. Cusemit restarts when it is done.")
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            when (val current = state) {
                is UpdateState.Available -> {
                    UiButton({ update(current.release) }, kind = ButtonKind.Primary, icon = Lucide.Download, label = "Update")
                    if (current.release.pageUrl.isNotBlank()) {
                        UiButton({ openUrl(context, current.release.pageUrl) }, kind = ButtonKind.Ghost, icon = Lucide.ExternalLink, label = "Release page")
                    }
                }
                is UpdateState.Downloading -> UiButton({ job?.cancel() }, icon = Lucide.X, label = "Cancel")
                is UpdateState.Installing -> UiButton({ update(current.release) }, icon = Lucide.RotateCcw, label = "Install again")
                UpdateState.Checking -> UiButton({}, enabled = false, icon = Lucide.LoaderCircle, label = "Checking…")
                else -> UiButton(::check, icon = Lucide.RotateCcw, label = "Check for updates")
            }
        }
    }
}

@Composable
internal fun ProgressBar(progress: Float) {
    Box(Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)).background(C.SliderTrack)) {
        Box(Modifier.fillMaxWidth(progress.coerceIn(0f, 1f)).fillMaxHeight().background(C.Primary))
    }
}
