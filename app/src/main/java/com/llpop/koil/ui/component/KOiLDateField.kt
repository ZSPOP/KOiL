package com.llpop.koil.ui.component

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.dp
import com.llpop.koil.ui.component.fieldSurfaceColor
import com.llpop.koil.R
import top.yukonga.miuix.kmp.basic.DropdownArrowEndAction
import top.yukonga.miuix.kmp.glass.GlassTextFieldDefaults
import top.yukonga.miuix.kmp.glass.glassPopupAnchorValue
import top.yukonga.miuix.kmp.glass.rememberGlassPopupAnchor
import top.yukonga.miuix.kmp.theme.MiuixTheme
import com.llpop.koil.ui.theme.KOiLType
import com.llpop.koil.ui.component.icons.KOiLIcons

/**
 * The date picker field (shared by back-entry / edit / home entry).
 * A tap opens an anchored dropdown calendar (KOiLDatePickerDialog: hugging the field below, flipping up when space runs out, its own Popup so it is never covered).
 * - onDateSelected != null: tappable selection (back-entry / edit)
 * - onDateSelected == null: read-only display (home entry, keeping the same structure; passing a callback later makes it editable directly)
 */
@Composable
fun KOiLDateField(
    modifier: Modifier = Modifier,
    date: String,
    recordDates: Set<String> = emptySet(),
    onDateSelected: ((String) -> Unit)? = null,
) {
    var showPicker by remember { mutableStateOf(false) }
    var fieldBounds by remember { mutableStateOf<IntRect?>(null) }
    // The date value text is the anchor: the calendar panel expands from the value and the value fades during expansion (the same path as province / grade)
    val popupAnchor = rememberGlassPopupAnchor()
    Column(modifier = modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = KOiLIcons.Date,
                contentDescription = null,
                tint = MiuixTheme.colorScheme.onBackgroundVariant,
                modifier = Modifier.size(14.dp),
            )
            Spacer(Modifier.width(4.dp))
            Text(
                text = stringResource(R.string.koil_add_date),
                fontSize = KOiLType.BodySmall,
                color = MiuixTheme.colorScheme.onBackgroundVariant,
            )
        }
        Spacer(Modifier.height(6.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                // No fixed height any more: isomorphic to GlassTextField (same padding + same single-line text height),
                // the heights come out equal naturally and are unaffected by system font scaling
                .clip(RoundedCornerShape(GlassTextFieldDefaults.CornerRadius))
                .background(fieldSurfaceColor())
                .onGloballyPositioned {
                    val b = it.boundsInWindow()
                    fieldBounds = IntRect(b.left.toInt(), b.top.toInt(), b.right.toInt(), b.bottom.toInt())
                }
                .clickable(enabled = onDateSelected != null) { showPicker = true }
                .padding(
                    horizontal = GlassTextFieldDefaults.InsideMargin.width,
                    vertical = GlassTextFieldDefaults.InsideMargin.height,
                ),
            contentAlignment = Alignment.CenterStart,
        ) {
            // When the date is selectable (onDateSelected != null) a dropdown chevron shows on the right (aligned with the grade / province fields); read-only shows none
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = date,
                    style = MiuixTheme.textStyles.main,
                    fontWeight = FontWeight.Bold,
                    color = MiuixTheme.colorScheme.onBackground,
                    maxLines = 1,
                    // The anchor hangs directly on the date value: panel's left edge = value's left edge, vertical = value's top
                    modifier = Modifier
                        .then(if (onDateSelected != null) Modifier.weight(1f) else Modifier)
                        .glassPopupAnchorValue(popupAnchor),
                )
                if (onDateSelected != null) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        DropdownArrowEndAction(actionColor = MiuixTheme.colorScheme.onBackgroundVariant)
                    }
                }
            }
        }
    }
    if (showPicker && onDateSelected != null) {
        KOiLDatePickerDialog(
            initialDate = date,
            recordDates = recordDates,
            onDismiss = { showPicker = false },
            onConfirm = { selected ->
                onDateSelected(selected)
                showPicker = false
            },
            anchorBounds = fieldBounds,
            anchor = popupAnchor,
        )
    }
}
