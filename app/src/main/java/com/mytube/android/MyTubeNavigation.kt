package com.mytube.android

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mytube.android.navigation.AppDestination
import com.mytube.android.navigation.topLevelDestinations

private val selectedPill = Brush.horizontalGradient(
    listOf(Color(0xFF761A35), Color(0xFFAE2040)),
)

@Composable
internal fun MyTubeNavigationBar(
    currentDestination: AppDestination,
    onDestinationSelected: (AppDestination) -> Unit,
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
            Row(Modifier.fillMaxWidth().selectableGroup()) {
                topLevelDestinations.forEachIndexed { index, destination ->
                    val active = currentDestination == destination
                    Column(
                        modifier = Modifier.weight(1f).selectable(
                            selected = active,
                            role = Role.Tab,
                            onClick = { onDestinationSelected(destination) },
                        ).padding(top = 7.dp, bottom = 6.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Box(
                            Modifier.size(52.dp, 28.dp).then(
                                if (active) Modifier.background(selectedPill, CircleShape)
                                    .border(1.dp, accent, CircleShape) else Modifier,
                            ),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = destination.icon,
                                contentDescription = null,
                                modifier = Modifier.size(20.dp),
                                tint = if (active) Color.White else colors.onSurfaceVariant,
                            )
                        }
                        Text(
                            text = labels[index],
                            maxLines = 1,
                            color = if (active) accent else colors.onSurfaceVariant,
                            style = style.copy(fontSize = labelSize),
                        )
                    }
                }
            }
        }
    }
}
