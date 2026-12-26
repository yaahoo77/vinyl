package pl.winyl.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Home
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import pl.winyl.R

@Composable
fun BottomBar(selected: Tab?, onSelect: (Tab) -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier
            .fillMaxWidth()
            .background(WinylColors.Background)
            .navigationBarsPadding()
            .selectableGroup(),
    ) {
        Tab.entries.forEach { tab ->
            BottomBarItem(
                icon = when (tab) {
                    Tab.START -> rememberVectorPainter(Icons.Filled.Home)
                    Tab.COLLECTION -> painterResource(R.drawable.ic_collection)
                    Tab.ADD -> rememberVectorPainter(Icons.Filled.Add)
                },
                label = when (tab) {
                    Tab.START -> "Start"
                    Tab.COLLECTION -> "Kolekcja"
                    Tab.ADD -> "Dodaj"
                },
                isSelected = tab == selected,
                onClick = { onSelect(tab) },
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun BottomBarItem(icon: Painter, label: String, isSelected: Boolean, onClick: () -> Unit, modifier: Modifier) {
    val color = if (isSelected) WinylColors.Text else WinylColors.TextSecondary
    Column(
        modifier = modifier
            .selectable(selected = isSelected, role = Role.Tab, onClick = onClick)
            .heightIn(min = 64.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
    ) {
        Icon(icon, contentDescription = null, tint = color)
        Text(label, color = color, style = MaterialTheme.typography.labelSmall, maxLines = 1)
    }
}
