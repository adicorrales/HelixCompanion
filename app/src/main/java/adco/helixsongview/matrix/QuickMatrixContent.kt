package adco.helixsongview.matrix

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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import adco.helixsongview.R
import adco.helixmidimixer.data.model.ChannelState
import adco.helixmidimixer.data.model.MidiCcMapping
import adco.helixmidimixer.data.model.OutputGroup
import adco.helixmidimixer.data.repository.QuickMatrixSettings
import adco.helixmidimixer.ui.components.ChannelStrip
import adco.helixmidimixer.ui.dialogs.EditChannelNameDialog
import adco.helixmidimixer.ui.theme.HelixBackground
import adco.helixmidimixer.ui.theme.HelixBadgeBg
import adco.helixmidimixer.ui.theme.HelixCardBorder
import adco.helixmidimixer.ui.theme.HelixGreenBorder
import adco.helixmidimixer.ui.theme.HelixGreenHeader
import adco.helixmidimixer.ui.theme.HelixGreenPrimary
import adco.helixmidimixer.ui.theme.HelixMidiMixerTheme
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

    QuickMatrixContent(
        settings = settings,
        channelStates = channelStates,
        midiCcMapping = midiCcMapping,
        onSelectGroup = viewModel::selectGroup,
        onVolumeChanged = { channelIndex, value ->
            viewModel.updateVolume(channelIndex, value)
        },
        onMuteToggled = { channelIndex, muted ->
            viewModel.toggleMute(channelIndex, muted)
        },
        onSoloToggled = { channelIndex, soloed ->
            viewModel.toggleSolo(channelIndex, soloed)
        },
        onRenameChannel = { channelIndex, newName ->
            viewModel.renameChannel(channelIndex, newName)
        },
        modifier = modifier
    )
}

@Composable
internal fun QuickMatrixContent(
    settings: QuickMatrixSettings,
    channelStates: List<ChannelState>,
    midiCcMapping: MidiCcMapping,
    onSelectGroup: (OutputGroup) -> Unit,
    onVolumeChanged: (Int, Int) -> Unit,
    onMuteToggled: (Int, Boolean) -> Unit,
    onSoloToggled: (Int, Boolean) -> Unit,
    onRenameChannel: (Int, String) -> Unit,
    modifier: Modifier = Modifier
) {
    var renameTarget by remember { mutableStateOf<ChannelState?>(null) }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .fillMaxHeight()
            .background(HelixBackground)
            .padding(horizontal = 8.dp, vertical = 6.dp)
    ) {
        QuickOutputSelector(
            selectedGroup = settings.group,
            onSelect = onSelectGroup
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
                                onVolumeChanged(channelState.channelIndex, newValue)
                            },
                            onPanChanged = {},
                            onMuteToggled = { muted ->
                                onMuteToggled(channelState.channelIndex, muted)
                            },
                            onSoloToggled = { soloed ->
                                onSoloToggled(channelState.channelIndex, soloed)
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
                onRenameChannel(target.channelIndex, newName)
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

@Preview(showBackground = true, widthDp = 420, heightDp = 640)
@Composable
fun QuickMatrixContentPreview() {
    HelixMidiMixerTheme {
        QuickMatrixContent(
            settings = QuickMatrixSettings(
                group = OutputGroup.OUTPUT_1_4,
                channelIndices = listOf(0, 5, 16, 17)
            ),
            channelStates = listOf(
                ChannelState(
                    group = OutputGroup.OUTPUT_1_4,
                    channelIndex = 0,
                    volume = 108
                ),
                ChannelState(
                    group = OutputGroup.OUTPUT_1_4,
                    channelIndex = 5,
                    volume = 96,
                    isMuted = true
                ),
                ChannelState(
                    group = OutputGroup.OUTPUT_1_4,
                    channelIndex = 16,
                    customName = "USB In 1/2",
                    volume = 74
                ),
                ChannelState(
                    group = OutputGroup.OUTPUT_1_4,
                    channelIndex = 17,
                    volume = 52,
                    isSoloed = true
                )
            ),
            midiCcMapping = MidiCcMapping(),
            onSelectGroup = {},
            onVolumeChanged = { _, _ -> },
            onMuteToggled = { _, _ -> },
            onSoloToggled = { _, _ -> },
            onRenameChannel = { _, _ -> }
        )
    }
}
