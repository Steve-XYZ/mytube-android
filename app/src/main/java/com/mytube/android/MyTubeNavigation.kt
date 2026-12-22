package com.mytube.android

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.material3.ripple
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Badge
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mytube.android.navigation.AppDestination
import com.mytube.android.navigation.DownloadsDestination
import com.mytube.android.navigation.topLevelDestinations
import com.mytube.android.ui.theme.Motion

private val selectedPill = Brush.horizontalGradient(
    listOf(Color(0xFF761A35), Color(0xFFAE2040)),
)

@Composable
internal fun MyTubeNavigationBar(
    currentDestination: AppDestination,
    onDestinationSelected: (AppDestination) -> Unit,
    activeDownloads: Int = 0,
) {
    val colors = MaterialTheme.colorScheme
    val dark = colors.surfaceContainerLowest.luminance() < 0.5f
    val accent = if (dark) Color(0xFFFF627A) else colors.primary
    Column(Modifier.background(colors.surfaceContainerLowest)) {
        HorizontalDivider(color = colors.outlineVariant)
        // Measure after applying any side navigation insets in landscape.
        BoxWithConstraints(
            Modifier.fillMaxWidth().windowInsetsPadding(
                WindowInsets.navigationBars.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom),
            ),
        ) {
            val labels = topLevelDestinations.map { stringResource(it.label) }
            val style = MaterialTheme.typography.labelMedium.copy(
                fontSize = 12.sp, lineHeight = 17.sp, letterSpacing = 0.sp, fontWeight = FontWeight.Medium,
            )
            val measurer = rememberTextMeasurer()
            val widest = labels.maxOf { measurer.measure(it, style, softWrap = false).size.width }
            val labelSize = with(LocalDensity.current) {
                val available = (maxWidth / labels.size - 6.dp).toPx()
                val scale = (available / widest).coerceIn(0f, 1f)
                (style.fontSize.toPx() * scale).toSp()
            }
            val slot = maxWidth / labels.size
            val position by animateDpAsState(
                targetValue = slot * topLevelDestinations.indexOf(currentDestination) + (slot - 52.dp) / 2,
                animationSpec = spring(dampingRatio = 0.82f, stiffness = Spring.StiffnessMediumLow),
                label = "selected tab",
            )
            Box(
                Modifier.offset { IntOffset(position.roundToPx(), 7.dp.roundToPx()) }.size(52.dp, 28.dp)
                    .background(selectedPill, CircleShape).border(1.dp, accent, CircleShape),
            )
            Row(Modifier.fillMaxWidth().selectableGroup()) {
                topLevelDestinations.forEachIndexed { index, destination ->
                    val active = currentDestination == destination
                    val iconTint by animateColorAsState(
                        if (active) Color.White else colors.onSurfaceVariant, tween(Motion.Standard), label = "icon",
                    )
                    val labelTint by animateColorAsState(
                        if (active) accent else colors.onSurfaceVariant, tween(Motion.Standard), label = "label",
                    )
                    val busy = if (destination == DownloadsDestination) activeDownloads else 0
                    val busyLabel = if (busy > 0) pluralStringResource(R.plurals.nav_active_downloads, busy, busy) else null
                    val touch = remember { MutableInteractionSource() }
                    Column(
                        modifier = Modifier.weight(1f).selectable(
                            selected = active,
                            interactionSource = touch,
                            indication = null,
                            role = Role.Tab,
                            onClick = { onDestinationSelected(destination) },
                        ).semantics { if (busyLabel != null) stateDescription = busyLabel }
                            .padding(top = 7.dp, bottom = 6.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Box(
                            // Press and focus feedback has the shape of the pill, not of the whole slot.
                            Modifier.size(52.dp, 28.dp).indication(touch, ripple(bounded = false, radius = 30.dp)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = destination.icon,
                                contentDescription = null,
                                modifier = Modifier.size(20.dp),
                                tint = iconTint,
                            )
                            // Keep the last count while the badge shrinks away.
                            var shown by remember { mutableIntStateOf(busy) }
                            if (busy > 0) shown = busy
                            androidx.compose.animation.AnimatedVisibility(
                                visible = busy > 0,
                                modifier = Modifier.align(Alignment.TopEnd),
                                enter = scaleIn(spring(dampingRatio = 0.55f, stiffness = Spring.StiffnessMedium)) + fadeIn(),
                                exit = scaleOut() + fadeOut(),
                            ) {
                                Badge(
                                    Modifier.clearAndSetSemantics {},
                                    containerColor = if (active) Color.White else accent,
                                    contentColor = if (active) Color(0xFF761A35) else colors.surfaceContainerLowest,
                                ) { Text(if (shown > 99) "99+" else shown.toString()) }
                            }
                        }
                        Text(
                            text = labels[index],
                            maxLines = 1,
                            color = labelTint,
                            style = style.copy(fontSize = labelSize),
                        )
                    }
                }
            }
        }
    }
}
