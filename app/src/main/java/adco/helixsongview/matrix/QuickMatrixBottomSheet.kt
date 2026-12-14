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
import adco.helixsongview.interfaces.MainActivityInterface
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

    // Let the sheet fill most of the screen and let the Compose content fill
    // the remaining height, so the fader never overflows the visible area.
    override fun getMaxHeightFraction(): Float = 0.80f
    override fun getWidthFraction(): Float = 0.60f

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = BottomSheetQuickMatrixBinding.inflate(inflater, container, false)
        binding.quickMatrixTitle.setText(R.string.quick_matrix)
        binding.quickMatrixClose.setOnClickListener { dismiss() }

        val palette = (requireContext() as? MainActivityInterface)?.getPalette()
        if (palette != null) {
            binding.quickMatrixTitle.setTextColor(palette.textColor)
            binding.quickMatrixClose.setFABIconColor(palette.textColor)
        }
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
