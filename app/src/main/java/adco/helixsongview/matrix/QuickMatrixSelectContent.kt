package adco.helixsongview.matrix

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import adco.helixsongview.R
import adco.helixmidimixer.data.model.ChannelConfig
import adco.helixmidimixer.data.model.headerTag
import adco.helixmidimixer.data.repository.DataStoreRepository
import adco.helixmidimixer.ui.theme.HelixBackground
import adco.helixmidimixer.ui.theme.HelixCardBorder
import adco.helixmidimixer.ui.theme.HelixGreenPrimary
import adco.helixmidimixer.ui.theme.HelixTextPrimary
import adco.helixmidimixer.ui.theme.HelixTextSecondary

@Composable
fun QuickMatrixSelectContent(
    viewModel: QuickMatrixSettingsViewModel,
    modifier: Modifier = Modifier
) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val displayNames by viewModel.displayNames.collectAsStateWithLifecycle()
    val midiCcMapping by viewModel.midiCcMapping.collectAsStateWithLifecycle()

    val configuration = LocalConfiguration.current
    val contentHeight = (configuration.screenHeightDp * 0.72f)
        .coerceIn(240f, 560f)
        .dp

    Column(
        modifier = modifier
            .fillMaxWidth()
            .height(contentHeight)
            .background(HelixBackground)
            .navigationBarsPadding()
            .padding(horizontal = 12.dp, vertical = 8.dp)
    ) {
        QuickOutputSelector(
            selectedGroup = settings.group,
            onSelect = viewModel::selectGroup
        )

        Spacer(modifier = Modifier.height(8.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = stringResource(R.string.quick_matrix_channels),
                style = MaterialTheme.typography.labelLarge.copy(
                    fontWeight = FontWeight.Bold,
                    color = HelixTextPrimary
                )
            )
            Text(
                text = "${settings.channelIndices.size} / ${DataStoreRepository.QUICK_MATRIX_MAX_CHANNELS}",
                style = MaterialTheme.typography.labelMedium.copy(
                    fontWeight = FontWeight.Bold,
                    color = HelixGreenPrimary
                )
            )
        }

        Text(
            text = stringResource(R.string.quick_matrix_choose_help),
            style = MaterialTheme.typography.labelSmall.copy(color = HelixTextSecondary),
            modifier = Modifier.padding(top = 2.dp, bottom = 4.dp)
        )

        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            contentPadding = PaddingValues(bottom = 8.dp)
        ) {
            items(ChannelConfig.DEFAULT_CONFIGS, key = { it.index }) { config ->
                val selected = config.index in settings.channelIndices
                val enabled = if (selected) {
                    settings.channelIndices.size > 1
                } else {
                    settings.channelIndices.size < DataStoreRepository.QUICK_MATRIX_MAX_CHANNELS
                }
                val volumeCc = midiCcMapping.getChannelCc(settings.group, config.index).volumeCc
                val displayName = displayNames[config.index] ?: config.defaultName

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(enabled = enabled) {
                            viewModel.toggleChannel(config.index)
                        }
                        .padding(vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Checkbox(
                        checked = selected,
                        onCheckedChange = null,
                        enabled = enabled,
                        colors = CheckboxDefaults.colors(
                            checkedColor = HelixGreenPrimary,
                            uncheckedColor = HelixCardBorder,
                            checkmarkColor = HelixBackground,
                            disabledCheckedColor = HelixGreenPrimary.copy(alpha = 0.35f),
                            disabledUncheckedColor = HelixCardBorder.copy(alpha = 0.35f)
                        )
                    )

                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .padding(end = 8.dp)
                    ) {
                        Text(
                            text = config.headerTag,
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontWeight = FontWeight.Bold,
                                color = if (enabled) HelixTextPrimary else HelixTextSecondary
                            )
                        )
                        Text(
                            text = displayName,
                            style = MaterialTheme.typography.labelSmall.copy(
                                color = HelixTextSecondary
                            ),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    Text(
                        text = "CC $volumeCc",
                        style = MaterialTheme.typography.labelSmall.copy(
                            color = HelixTextSecondary
                        )
                    )
                }

                HorizontalDivider(color = HelixCardBorder.copy(alpha = 0.6f))
            }
        }

    }
}
