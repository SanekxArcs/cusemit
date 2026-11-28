package dev.od.cusemit

import androidx.compose.runtime.mutableStateListOf

enum class ToastKind { Success, Error, Info }

class Toast(
    val id: Long,
    val kind: ToastKind,
    val message: String,
    val description: String?,
    val durationMs: Long,
    val actionLabel: String?,
    val onAction: (() -> Unit)?,
    /** Runs when the toast leaves without its action being pressed. */
    val onDismiss: (() -> Unit)?,
)

/** Bottom-centre notifications, the counterpart of the web app's `sonner` toasts. */
object Toasts {
    val items = mutableStateListOf<Toast>()
    private var nextId = 1L

    fun show(
        kind: ToastKind,
        message: String,
        description: String? = null,
        durationMs: Long = 4000,
        actionLabel: String? = null,
        onAction: (() -> Unit)? = null,
        onDismiss: (() -> Unit)? = null,
    ) {
        items += Toast(nextId++, kind, message, description, durationMs, actionLabel, onAction, onDismiss)
        while (items.size > 3) dismiss(items.first())
    }

    fun success(message: String) = show(ToastKind.Success, message)
    fun error(message: String) = show(ToastKind.Error, message, durationMs = 6000)
    fun info(message: String) = show(ToastKind.Info, message)

    fun dismiss(toast: Toast, viaAction: Boolean = false) {
        if (!items.remove(toast)) return
        if (viaAction) toast.onAction?.invoke() else toast.onDismiss?.invoke()
    }
}
