package com.whiskywise.app.ui.detail

import android.os.Bundle
import android.view.*
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.core.content.ContextCompat
import androidx.core.os.bundleOf
import androidx.core.view.MenuHost
import androidx.core.view.MenuProvider
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.navigation.fragment.findNavController
import androidx.viewpager2.widget.ViewPager2
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import com.whiskywise.app.R
import com.whiskywise.app.databinding.FragmentDetailBinding
import com.whiskywise.app.util.TokenStore
import com.whiskywise.app.util.WhiskyShareCard
import com.whiskywise.app.util.formatAbv
import com.whiskywise.app.util.formatDate
import com.whiskywise.app.util.formatPrice
import com.whiskywise.app.util.formatScore
import kotlinx.coroutines.launch

class DetailFragment : Fragment() {

    private var _binding: FragmentDetailBinding? = null
    private val binding get() = _binding!!
    private val vm: DetailViewModel by viewModels()
    private lateinit var photoPagerAdapter: PhotoPagerAdapter

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentDetailBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val id = arguments?.getInt("whiskyId") ?: return
        val isWishlist = arguments?.getBoolean("isWishlist", false) ?: false

        val store     = TokenStore(requireContext())
        val serverUrl = store.getServerUrl() ?: ""
        val token     = store.getToken() ?: ""
        val currencySymbol = store.getCurrencySymbol()
        val currencyCode   = store.getCurrencyCode()

        photoPagerAdapter = PhotoPagerAdapter(requireContext(), serverUrl, token)
        binding.viewPagerPhotos.adapter = photoPagerAdapter

        // Update dot indicators whenever the page changes.
        binding.viewPagerPhotos.registerOnPageChangeCallback(object : ViewPager2.OnPageChangeCallback() {
            override fun onPageSelected(position: Int) = updateDots(position)
        })

        val menuHost: MenuHost = requireActivity()
        menuHost.addMenuProvider(object : MenuProvider {
            override fun onCreateMenu(menu: Menu, menuInflater: MenuInflater) {
                menuInflater.inflate(R.menu.menu_detail, menu)
            }
            override fun onMenuItemSelected(menuItem: MenuItem): Boolean {
                return when (menuItem.itemId) {
                    R.id.action_share -> {
                        val whisky = vm.whisky.value ?: return false
                        lifecycleScope.launch {
                            WhiskyShareCard.share(requireContext(), whisky, serverUrl, token, isWishlist = false)
                        }
                        true
                    }
                    R.id.action_edit -> {
                        if (isWishlist) {
                            findNavController().navigate(
                                R.id.action_detail_to_edit_wishlist,
                                bundleOf("whiskyId" to id),
                            )
                        } else {
                            findNavController().navigate(
                                R.id.action_detail_to_edit,
                                bundleOf("whiskyId" to id),
                            )
                        }
                        true
                    }
                    R.id.action_delete -> { confirmDelete(); true }
                    else -> false
                }
            }
        }, viewLifecycleOwner, Lifecycle.State.RESUMED)

        vm.whisky.observe(viewLifecycleOwner) { w ->
            if (w == null) return@observe

            binding.tvName.text       = w.name
            binding.tvDistillery.text = w.distillery ?: "—"
            binding.tvRegion.text     = w.region ?: "—"
            binding.tvAge.text        = w.age ?: "—"
            binding.tvAbv.text        = w.abv.formatAbv(currencyCode)
            binding.tvScore.text      = w.score.formatScore(currencyCode)
            binding.tvStatus.text     = w.status?.replaceFirstChar { it.uppercase() } ?: "—"
            val level = w.remainingPercent
            val volume = if (level != null && w.bottleSizeMl != null) " · ${(w.bottleSizeMl * level + 50) / 100} / ${w.bottleSizeMl} mL" else ""
            binding.tvBottleLevel.text = "Bottle remaining: " + (level?.let { "$it%" } ?: "Unknown") + volume +
                (if (w.status == "open" && level != null && level <= 15) " · Low bottle" else "")
            binding.tvBottleLevel.append(" · ${w.backupCount ?: 0} backups")
            binding.tvBottleLevel.visibility = if (w.wishlist) View.GONE else View.VISIBLE
            binding.bottleProgress.visibility = if (w.wishlist || level == null) View.GONE else View.VISIBLE
            binding.bottleProgress.progress = level ?: 0
            binding.btnAdjustLevel.visibility = if (!w.wishlist && (w.status == "open" || (w.status == "finished" && (w.backupCount ?: 0) > 0))) View.VISIBLE else View.GONE
            binding.btnAdjustLevel.text = if (w.status == "finished") "Open backup" else "Adjust remaining"
            binding.btnAdjustLevel.setOnClickListener {
                if (w.status == "finished") {
                    MaterialAlertDialogBuilder(requireContext()).setTitle("Open backup bottle?").setPositiveButton("Open") { _, _ -> vm.openBackup(id) }.setNegativeButton("Cancel", null).show()
                    return@setOnClickListener
                }
                val seek = android.widget.SeekBar(requireContext()).apply {
                    max = 20
                    progress = ((level ?: 100) + 2) / 5
                }
                val label = android.widget.TextView(requireContext()).apply { text = "${seek.progress * 5}%" }
                val panel = android.widget.LinearLayout(requireContext()).apply {
                    orientation = android.widget.LinearLayout.VERTICAL
                    setPadding(32, 16, 32, 16)
                    addView(label)
                    addView(seek)
                }
                seek.setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(s: android.widget.SeekBar, p: Int, fromUser: Boolean) { label.text = "${p * 5}%" }
                    override fun onStartTrackingTouch(s: android.widget.SeekBar) {}
                    override fun onStopTrackingTouch(s: android.widget.SeekBar) {}
                })
                MaterialAlertDialogBuilder(requireContext()).setTitle("Bottle remaining").setView(panel)
                    .setPositiveButton("Save") { _, _ -> vm.updateLevel(id, seek.progress * 5) }
                    .setNegativeButton("Cancel", null).show()
            }
            binding.tvRetiredBadge.visibility = if (w.retired) View.VISIBLE else View.GONE
            binding.tvPrice.text      = w.price.formatPrice(currencySymbol, currencyCode)
            binding.tvStore.text      = w.store ?: "—"
            binding.tvNose.text       = w.nose?.ifBlank { "—" } ?: "—"
            binding.tvPalate.text     = w.palate?.ifBlank { "—" } ?: "—"
            binding.tvFinish.text     = w.finish?.ifBlank { "—" } ?: "—"
            binding.tvNotes.text      = w.notes?.ifBlank { "—" } ?: "—"
            binding.tvFlavor.text     = w.flavorProfile?.replaceFirstChar { it.uppercase() } ?: "—"
            binding.tvCreatedAt.text  = w.createdAt.formatDate()
            binding.tvUpdatedAt.text  = w.updatedAt.formatDate()
            if (!w.lastTasted.isNullOrBlank()) {
                binding.layoutLastTasted.visibility = View.VISIBLE
                binding.tvLastTasted.text = w.lastTasted.formatDate()
            } else {
                binding.layoutLastTasted.visibility = View.GONE
            }

            if (!w.barcode.isNullOrBlank()) {
                binding.layoutBarcode.visibility = View.VISIBLE
                binding.tvBarcode.text = w.barcode
            } else {
                binding.layoutBarcode.visibility = View.GONE
            }

            // Load photos into pager; hide the container entirely if none exist.
            photoPagerAdapter.submitPhotos(w.photoFront, w.photoBack, w.photoCask, w.updatedAt)
            val photoCount = photoPagerAdapter.count()
            binding.photoContainer.visibility = if (photoCount > 0) View.VISIBLE else View.GONE
            buildDots(photoCount)
            updateDots(0)

            binding.radarView.setValues(
                woody     = w.radarWoody,
                smoky     = w.radarSmoky,
                cereal    = w.radarCereal,
                floral    = w.radarFloral,
                fruity    = w.radarFruity,
                medicinal = w.radarMedicinal,
                fiery     = w.radarFiery,
            )
        }

        vm.isLoading.observe(viewLifecycleOwner) {
            binding.progressBar.visibility = if (it) View.VISIBLE else View.GONE
        }
        vm.error.observe(viewLifecycleOwner) { err ->
            if (err != null) Snackbar.make(binding.root, err, Snackbar.LENGTH_LONG).show()
        }

        vm.load(id)
    }

    // ── Dot indicators ────────────────────────────────────────────────────────

    private fun buildDots(count: Int) {
        binding.dotsContainer.removeAllViews()
        if (count <= 1) return          // no dots needed for 0 or 1 photo
        repeat(count) {
            val dot = ImageView(requireContext()).apply {
                setImageDrawable(
                    ContextCompat.getDrawable(requireContext(), R.drawable.dot_indicator_inactive)
                )
            }
            val params = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { setMargins(6, 0, 6, 0) }
            binding.dotsContainer.addView(dot, params)
        }
    }

    private fun updateDots(activeIndex: Int) {
        val dots = binding.dotsContainer
        for (i in 0 until dots.childCount) {
            val dot = dots.getChildAt(i) as? ImageView ?: continue
            dot.setImageDrawable(
                ContextCompat.getDrawable(
                    requireContext(),
                    if (i == activeIndex) R.drawable.dot_indicator_active
                    else R.drawable.dot_indicator_inactive,
                )
            )
        }
    }

    // ── Delete ────────────────────────────────────────────────────────────────

    private fun confirmDelete() {
        val id = arguments?.getInt("whiskyId") ?: return
        MaterialAlertDialogBuilder(requireContext())
            .setTitle("Delete whisky?")
            .setMessage("This cannot be undone.")
            .setPositiveButton("Delete") { _, _ ->
                vm.delete(id) { ok ->
                    if (ok) findNavController().popBackStack()
                    else Snackbar.make(binding.root, "Delete failed", Snackbar.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    override fun onDestroyView() { super.onDestroyView(); _binding = null }
}
