package com.llpop.koil.ui.component

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.SnackbarDuration
import top.yukonga.miuix.kmp.basic.SnackbarHost
import top.yukonga.miuix.kmp.basic.SnackbarHostState

/**
 * The hint channel: everything on screen is the library's, unchanged.
 *
 * Drawing, entrance, exit, the sideways swipe and its settle, the dismiss icon, the accessibility announcements —
 * all of it runs inside miuix's own [SnackbarHost]. Nothing here imitates or re-implements any of it.
 *
 * The class exists for the one thing that is not drawing: **a hint must not outlive the page that raised it**. The
 * library's `removeEntry` is internal, so the whole state is replaced on a route change ([clearAll]); the old state
 * keeps finishing its own capsules on the root scope with no host attached, and the new one starts empty. That is the
 * entire reason this wrapper exists.
 *
 * Coroutines ride the root scope (see `MainScreen`), never a page's: a page-scoped `showSnackbar` was cancelled the
 * moment the user navigated away, which left its entry in the state forever — that was the secondary-page leftover.
 */
class HintHost(private val scope: CoroutineScope) {
    /** The state currently drawn by [HintLayer]; replaced wholesale by [clearAll]. */
    var hostState by mutableStateOf(SnackbarHostState())
        private set

    /**
     * The route the capsule now on screen was raised on, or null when the channel is empty.
     *
     * Read by [HintLayer] during composition: a top-of-stack change has to be invisible on the **first** frame, and a
     * `LaunchedEffect` that clears afterwards cannot promise that — it runs after the frame is already composed, so the old
     * capsule is drawn once at the new page's inset and visibly jumps before disappearing. Comparing this against the
     * current route in composition removes that frame instead of hiding it.
     */
    var shownOnRoute by mutableStateOf<Any?>(null)
        private set

    /** The route [show] is being called from. A plain field, not state: it is only read at show time. */
    private var currentRoute: Any? = null

    /** Binds the route that [show] records; called from the root screen as the back stack's top changes. */
    fun bindRoute(route: Any?) {
        currentRoute = route
    }

    /** Adds [message]; the caller never waits for it. Concurrent calls all show — the library appends under a lock. */
    fun show(
        message: String,
        withDismissAction: Boolean = false,
        duration: SnackbarDuration = SnackbarDuration.Short,
    ) {
        val target = hostState
        shownOnRoute = currentRoute
        scope.launch { target.showSnackbar(message, null, withDismissAction, duration) }
    }

    /**
     * Drops everything on screen.
     *
     * Called from `MainScreen` when the back stack's top changes, so a secondary-page result cannot linger over the
     * page the user returned to. Swapping the state is the only way in from outside, because `removeEntry` is
     * internal — and it changes nothing about how a hint looks, moves or animates.
     */
    fun clearAll() {
        shownOnRoute = null
        hostState = SnackbarHostState()
    }
}

/**
 * Global hint channel: created by `MainScreen`'s root Scaffold and consumed through [rememberSnackbar], so each page
 * gets "show one hint" without its own Toast / Snackbar host.
 *
 * Why it lives at the root rather than each page's own Scaffold: a hint must sit above pages and the bottom bar, and
 * actions inside dialogs (such as clearing crash logs) share the same channel.
 */
val LocalSnackbarHostState = compositionLocalOf<HintHost?> { null }

/**
 * The hint layer: a plain [SnackbarHost] over the full screen, pinned to its bottom edge.
 *
 * Both layout pieces below are the caller's half of the contract, not a change to the library's behaviour:
 * - **the full-screen box is required**: the host applies the `modifier` it is given to its own container and lays its
 *   capsules out against that container, so without an owning full-screen parent the capsule sits at the top;
 * - **the content is centred here**: the host's list item spans the full width with its content laid out from the start,
 *   so the capsule needs centring from the inside.
 *
 * It is a sibling of the overlay host, drawn **after** it (see `MainScreen`: `popupHost = { MiuixPopupHost(); HintLayer() }`),
 * so it sits above every dialog / sheet / dropdown while staying ordinary content of this window — which is what lets
 * the capsule sample the real backdrop for its glass and keeps it out of any panel's layout.
 */
@Composable
fun HintLayer(
    state: HintHost,
    bottomInset: Dp = 0.dp,
    routeKey: Any? = null,
) {
    // A capsule belongs to the page that raised it. When the top of the back stack changes, the frame that draws the new
    // page must already be empty: comparing the recorded route here happens during composition, one frame ahead of any
    // effect, so an old capsule never gets painted at the new page's inset (which read as "it flashes once on the page
    // you just returned to"). The empty state below draws nothing and is never shown a message.
    val sameRoute = routeKey == null || state.shownOnRoute == null || state.shownOnRoute == routeKey
    val emptyState = remember { SnackbarHostState() }
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
        SnackbarHost(
            state = if (sameRoute) state.hostState else emptyState,
            modifier = Modifier.padding(bottom = bottomInset),
            // Passed straight through, with no wrapper: the host centres its items itself, and its swipe threshold is a
            // fraction of the item's width. A `fillMaxWidth()` wrapper here made each item as wide as the screen, which
            // turned that threshold into half a screen — the capsule then felt like it would not follow the finger.
            content = { data -> KOiLSnackbarView(data) },
        )
    }
}

/**
 * Returns a "show one hint" function; when no host is present (previews / tests) it is a no-op and does not crash.
 *
 * Usage: `val snackbar = rememberSnackbar()`, then `snackbar(context.getString(R.string.x))`.
 *
 * Duration conventions (the library's own tiers):
 * - instant confirmations (province switched, entry saved, link not opened) use the default `Short` (4s) and are not worth a button;
 * - result-type ones (backup / restore, export, oil-price refresh "N rows written" etc.) pass `Long` (10s), and then
 *   `withDismissAction = true` is required — ten seconds of text should be dismissible by hand, and the official × icon is ready to use.
 */
@Composable
fun rememberSnackbar(
    duration: SnackbarDuration = SnackbarDuration.Short,
    withDismissAction: Boolean = false,
): (String) -> Unit {
    val host = LocalSnackbarHostState.current
    return remember(host, duration, withDismissAction) {
        { message ->
            host?.show(message, withDismissAction, duration)
        }
    }
}
