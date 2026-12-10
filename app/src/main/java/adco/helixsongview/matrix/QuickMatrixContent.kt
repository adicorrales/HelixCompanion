package adco.helixsongview.matrix

import android.content.res.Configuration
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Cable
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import adco.helixsongview.R
import adco.helixmidimixer.data.model.ChannelState
import adco.helixmidimixer.data.model.OutputGroup
import adco.helixmidimixer.ui.components.ChannelStrip
import adco.helixmidimixer.ui.dialogs.EditChannelNameDialog
import adco.helixmidimixer.ui.theme.HelixBackground
import adco.helixmidimixer.ui.theme.HelixBadgeBg
import adco.helixmidimixer.ui.theme.HelixCardBorder
import adco.helixmidimixer.ui.theme.HelixGreenBorder
import adco.helixmidimixer.ui.theme.HelixGreenHeader
import adco.helixmidimixer.ui.theme.HelixGreenPrimary
import adco.helixmidimixer.ui.theme.HelixTextPrimary
import adco.helixmidimixer.ui.theme.HelixTextSecondary

@Composable
fun QuickMatrixContent(
    viewModel: QuickMatrixViewModel,
    modifier: Modifier = Modifier
) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val channelStates by viewModel.channelStates.collectAsStateWithLifecycle()
    val midiCcMapping by viewModel.midiCcMapping.collectAsStateWithLifecycle()

    var renameTarget by remember { mutableStateOf<ChannelState?>(null) }

    val configuration = LocalConfiguration.current
    val isLandscape = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    // In landscape there is very little vertical room, so use almost the whole
    // window for the fader travel; in portrait keep the compact sheet.
    val contentHeight = if (isLandscape) {
        (configuration.screenHeightDp - 88).toFloat().coerceIn(240f, 520f).dp
    } else {
        // Portrait: use almost the full window so the vertical fader has
        // enough travel for fine volume adjustments on tablets/phones.
        (configuration.screenHeightDp - 96).toFloat().coerceIn(280f, 640f).dp
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .height(contentHeight)
            .background(HelixBackground)
            .padding(horizontal = 8.dp, vertical = 6.dp)
    ) {
        QuickOutputSelector(
            selectedGroup = settings.group,
            onSelect = viewModel::selectGroup
        )

        Spacer(modifier = Modifier.height(6.dp))

        if (channelStates.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = stringResource(R.string.quick_matrix_no_channels),
                    style = MaterialTheme.typography.bodySmall.copy(color = HelixTextSecondary)
                )
            }
        } else {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentAlignment = Alignment.Center
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxHeight()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    channelStates.forEach { channelState ->
                        val channelCc = midiCcMapping.getChannelCc(
                            settings.group,
                            channelState.channelIndex
                        )
                        ChannelStrip(
                            channelState = channelState,
                            volumeCc = channelCc.volumeCc,
                            panCc = channelCc.panCc,
                            muteCc = channelCc.muteCc,
                            soloCc = channelCc.soloCc,
                            onVolumeChanged = { newValue ->
                                viewModel.updateVolume(channelState.channelIndex, newValue)
                            },
                            onPanChanged = {},
                            onMuteToggled = { muted ->
                                viewModel.toggleMute(channelState.channelIndex, muted)
                            },
                            onSoloToggled = { soloed ->
                                viewModel.toggleSolo(channelState.channelIndex, soloed)
                            },
                            onHomeRouteChanged = {},
                            onOpenPanDialog = {},
                            onOpenVolumeDialog = {},
                            onChannelRenameRequested = { renameTarget = channelState },
                            isCompact = false,
                            showPan = false,
                            forceGreenPalette = true,
                            useGenericChannelIcon = true,
                            allowLabelRename = true,
                            modifier = Modifier
                                .width(88.dp)
                                .fillMaxHeight()
                        )
                    }
                }
            }
        }
    }

    renameTarget?.let { target ->
        EditChannelNameDialog(
            title = stringResource(R.string.quick_matrix_rename_title, target.headerTag),
            label = stringResource(R.string.quick_matrix_rename_hint, target.headerTag),
            currentName = target.effectiveName,
            onSaveName = { newName ->
                viewModel.renameChannel(target.channelIndex, newName)
                renameTarget = null
            },
            onDismiss = { renameTarget = null }
        )
    }
}

@Composable
internal fun QuickOutputSelector(
    selectedGroup: OutputGroup,
    onSelect: (OutputGroup) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        OutputGroup.entries.forEach { group ->
            val selected = group == selectedGroup
            val icon = when (group) {
                OutputGroup.OUTPUT_1_4 -> Icons.Rounded.Cable
                OutputGroup.XLR -> Icons.Rounded.Mic
                OutputGroup.PHONES -> Icons.Rounded.Headphones
            }
            val label = when (group) {
                OutputGroup.OUTPUT_1_4 -> stringResource(R.string.quick_matrix_output_quarter)
                OutputGroup.XLR -> stringResource(R.string.quick_matrix_output_xlr)
                OutputGroup.PHONES -> stringResource(R.string.quick_matrix_output_phones)
            }

            Row(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(6.dp))
                    .background(if (selected) HelixGreenHeader else HelixBadgeBg)
                    .border(
                        width = 1.dp,
                        color = if (selected) HelixGreenBorder else HelixCardBorder,
                        shape = RoundedCornerShape(6.dp)
                    )
                    .clickable { onSelect(group) }
                    .padding(horizontal = 6.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = label,
                    tint = if (selected) HelixGreenPrimary else HelixTextSecondary,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (selected) HelixTextPrimary else HelixTextSecondary
                    ),
                    maxLines = 1
                )
            }
        }
    }
}
