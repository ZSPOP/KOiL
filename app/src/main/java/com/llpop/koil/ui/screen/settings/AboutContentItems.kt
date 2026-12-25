package com.llpop.koil.ui.screen.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.llpop.koil.BuildConfig
import com.llpop.koil.R
import com.llpop.koil.ui.component.KoilAboutInfoCard
import com.llpop.koil.util.bestEffort
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.glass.GlassCard
import top.yukonga.miuix.kmp.preference.ArrowPreference

/**
 * The About page's three list items, kept apart from the page itself: each one is a self-contained
 * piece of the list (a spacer, the version card, the statement / open-source cards), so the page
 * only assembles them and owns the update state.
 */

/**
 * The hero's placeholder: the hero and the list are sibling nodes of the same Box and must overlap exactly,
 * otherwise the card presses on the capsule, or a seam appears between them. This only reserves space and takes
 * no clicks (the hero handles those itself).
 *
 * Height = hero content height + hero top padding + capsule to card. Two traps:
 * 1) onSizeChanged sits inside padding and measures the whole Column content, so the measured height already includes
 *    logo + version + status area + status area to capsule + the capsule itself — the capsule height must not be
 *    added again here, one extra adds a whole blank block (once 114dp extra);
 * 2) the hero starts from the page top, this item from after contentPadding, the difference being the top padding,
 *    which the caller has already offset.
 */
internal fun LazyListScope.aboutLogoSpacerItem(height: Dp, interactive: Boolean, onClick: () -> Unit) {
    item(key = "logoSpacer") {
        Spacer(
            Modifier
                .fillMaxWidth()
                .height(height)
                // The check-for-update tap lands here: the hero is a sibling above the list, so once it mounts pointerInput
                // it takes hits exclusively and eats the list's scrolling entirely (with a short wide-screen viewport the hero covers most of the screen,
                // showing as "cannot swipe, any swipe starts an update check"). So the list's first item takes the click and scrolling uses the native pipeline.
                .clickable(
                    enabled = interactive,
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = { onClick() },
                ),
        )
    }
}

/** The version card: name, versionCode, release date, and a tap to check for an update in place. */
internal fun LazyListScope.aboutInfoItem(releaseDate: String, onCheck: () -> Unit, onHeight: (Dp) -> Unit) {
    item(key = "updateInfo") {
        val density = LocalDensity.current
        Box(
            modifier = Modifier
                // onSizeChanged sits outside padding, so what is measured is this item's real footprint (including the bottom gap)
                .onSizeChanged { onHeight(with(density) { it.height.toDp() }) }
                .padding(horizontal = 12.dp)
                .padding(bottom = 12.dp),
        ) {
            KoilAboutInfoCard(
                versionName = BuildConfig.VERSION_NAME,
                versionCode = BuildConfig.VERSION_CODE,
                releaseDate = releaseDate,
                // The "app version" row checks in place when tapped, no navigation
                onCheck = onCheck,
            )
        }
    }
}

/** The statement and open-source cards, plus the tail that keeps the last card off the bottom edge. */
internal fun LazyListScope.aboutLinksItem(
    tailFillHeight: Dp,
    openSheet: String,
    onOpenSheet: (String) -> Unit,
    onHeight: (Dp) -> Unit,
) {
    item(key = "about") {
        val density = LocalDensity.current
        val uriHandler = LocalUriHandler.current
        Box {
            // Tail fill: only the difference needed for "viewport + heroSpacer" (≈ screen height − info card − this item's content),
            // no more fillParentMaxHeight free screen. A Box's height takes the larger of the two, so what is filled here is
            // the part where "the content does not fill one viewport": no full blank screen at the bottom (see the tailFillHeight comment).
            Spacer(Modifier.height(tailFillHeight))
            Column(
                modifier = Modifier
                    // Measure this item's content height (including padding bottom and the systemBars spacer), fed into the fill formula
                    .onSizeChanged { onHeight(with(density) { it.height.toDp() }) }
                    .padding(bottom = 12.dp),
            ) {
                // The statement is its own card, above "open source": the open-source card is full of English project names,
                // appending Chinese terms / privacy to its tail would break the continuity; split, both cards are uniform.
                GlassCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp)
                        .padding(bottom = 12.dp),
                ) {
                    ArrowPreference(
                        title = stringResource(R.string.koil_set_about_terms),
                        onClick = { onOpenSheet("terms") },
                        holdDownState = openSheet == "terms",
                    )
                    ArrowPreference(
                        title = stringResource(R.string.koil_set_about_privacy),
                        onClick = { onOpenSheet("privacy") },
                        holdDownState = openSheet == "privacy",
                    )
                }

                SmallTitle(text = stringResource(R.string.koil_about_open_source))
                // The official GlassCard: no self-sampling, only a translucent fill (official comment:
                // "The card does not sample or blur the backdrop itself"),
                // the underlying effect shows straight through); the hand-written textureBlur and colors override are both withdrawn
                GlassCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp)
                        .padding(bottom = 12.dp),
                ) {
                    val ossProjects = remember {
                        listOf(
                            "KOiL" to "https://github.com/ZSPOP/KOiL",
                            "Miuix" to "https://github.com/compose-miuix-ui/miuix",
                            "AndroidX" to "https://github.com/androidx/androidx",
                            "Kotlin" to "https://github.com/JetBrains/kotlin",
                            "Ktor" to "https://github.com/ktorio/ktor",
                            "Koin" to "https://github.com/InsertKoinIO/koin",
                        )
                    }
                    ossProjects.forEach { (name, url) ->
                        ArrowPreference(
                            title = name,
                            summary = url.removePrefix("https://"),
                            onClick = { bestEffort { uriHandler.openUri(url) } },
                        )
                    }
                }

                Spacer(Modifier.windowInsetsBottomHeight(WindowInsets.systemBars))
            }
        }
    }
}
