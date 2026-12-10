package adco.helixsongview.matrix

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.fragment.app.viewModels
import adco.helixsongview.R
import adco.helixsongview.customviews.BottomSheetCommon
import adco.helixsongview.databinding.BottomSheetQuickMatrixSelectBinding
import adco.helixmidimixer.ui.theme.HelixMidiMixerTheme

/**
 * Long-press layout editor: output selection plus all 19 hardware-order
 * channels with a hard 1..6 selection limit.
 */
class QuickMatrixSelectBottomSheet : BottomSheetCommon() {

    private var _binding: BottomSheetQuickMatrixSelectBinding? = null
    private val binding get() = _binding!!

    private val viewModel: QuickMatrixSettingsViewModel by viewModels {
        QuickMatrixSettingsViewModel.factory(requireContext().applicationContext)
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = BottomSheetQuickMatrixSelectBinding.inflate(inflater, container, false)
        binding.dialogHeading.setText(getString(R.string.quick_matrix_select_channels))
        binding.dialogHeading.setClose(this)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        binding.quickMatrixSelectCompose.setViewCompositionStrategy(
            ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed
        )
        binding.quickMatrixSelectCompose.setContent {
            HelixMidiMixerTheme {
                QuickMatrixSelectContent(viewModel = viewModel)
            }
        }
    }

    override fun onDestroyView() {
        _binding = null
        super.onDestroyView()
    }
}
