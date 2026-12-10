package adco.helixsongview.matrix

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.fragment.app.viewModels
import adco.helixsongview.R
import adco.helixsongview.customviews.BottomSheetCommon
import adco.helixsongview.databinding.BottomSheetQuickMatrixBinding
import adco.helixmidimixer.ui.theme.HelixMidiMixerTheme

/**
 * Short-press quick view: the selected channels for the active output, with
 * volume, mute/solo and editable labels. No per-strip channel selector; the
 * layout is configured in [QuickMatrixSelectBottomSheet].
 */
class QuickMatrixBottomSheet : BottomSheetCommon() {

    private var _binding: BottomSheetQuickMatrixBinding? = null
    private val binding get() = _binding!!

    private val viewModel: QuickMatrixViewModel by viewModels {
        QuickMatrixViewModel.factory(requireContext().applicationContext)
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = BottomSheetQuickMatrixBinding.inflate(inflater, container, false)
        binding.dialogHeading.setText(getString(R.string.quick_matrix))
        binding.dialogHeading.setClose(this)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        binding.quickMatrixCompose.setViewCompositionStrategy(
            ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed
        )
        binding.quickMatrixCompose.setContent {
            HelixMidiMixerTheme {
                QuickMatrixContent(viewModel = viewModel)
            }
        }
    }

    override fun onDestroyView() {
        _binding = null
        super.onDestroyView()
    }
}
