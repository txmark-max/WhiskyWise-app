package com.whiskywise.app.ui.detail

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.view.*
import android.widget.ImageView
import android.widget.SeekBar
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.Lifecycle
import androidx.core.view.MenuHost
import androidx.core.view.MenuProvider
import androidx.navigation.fragment.findNavController
import com.google.android.material.button.MaterialButton
import com.google.android.material.snackbar.Snackbar
import com.whiskywise.app.R
import com.whiskywise.app.databinding.FragmentEditWhiskyBinding
import com.whiskywise.app.api.WhiskyWiseRepository
import com.whiskywise.app.model.BarcodeProduct
import com.whiskywise.app.model.WhiskyRequest
import com.whiskywise.app.util.LOCALE_DOT
import com.whiskywise.app.util.LOCALE_COMMA
import com.whiskywise.app.util.formatForEdit
import com.whiskywise.app.util.TokenStore
import com.whiskywise.app.util.loadWhiskyPhoto
import java.io.File
import java.io.FileOutputStream
import kotlinx.coroutines.launch

class EditWhiskyFragment : Fragment() {

    private var _binding: FragmentEditWhiskyBinding? = null
    private val binding get() = _binding!!
    private val vm: EditWhiskyViewModel by viewModels()

    private var finishingSave = false
    private var editingId: Int = -1
    private var pendingSlot: String? = null
    private val uploadQueue = mutableMapOf<String, File>()
    private val deleteQueue = mutableSetOf<String>()

    private var cameraOutputUri: Uri? = null
    private var pendingCameraSlot: String? = null

    // ── Camera permission ─────────────────────────────────────────────────────

    private val cameraPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) {
                pendingCameraSlot?.let { launchCamera(it) }
            } else {
                Snackbar.make(binding.root, "Camera permission is required to take photos", Snackbar.LENGTH_LONG).show()
            }
            pendingCameraSlot = null
        }

    // ── Gallery picker ────────────────────────────────────────────────────────

    private val galleryPicker =
        registerForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
            uri ?: return@registerForActivityResult
            val slot = pendingSlot ?: return@registerForActivityResult
            pendingSlot = null
            handlePickedUri(uri, slot)
        }

    // ── Camera capture ────────────────────────────────────────────────────────

    private val cameraPicker =
        registerForActivityResult(ActivityResultContracts.TakePicture()) { success ->
            if (!success) return@registerForActivityResult
            val uri  = cameraOutputUri ?: return@registerForActivityResult
            val slot = pendingSlot      ?: return@registerForActivityResult
            cameraOutputUri = null
            pendingSlot     = null
            handlePickedUri(uri, slot)
        }

    // ── Barcode scanner ───────────────────────────────────────────────────────

    private val barcodeLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode == android.app.Activity.RESULT_OK) {
                val value = result.data
                    ?.getStringExtra(BarcodeScanActivity.EXTRA_BARCODE)
                    ?: return@registerForActivityResult
                binding.etBarcode.setText(value)
                if (editingId < 0) lookupBarcode(value)
            }
        }

    // ─────────────────────────────────────────────────────────────────────────

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentEditWhiskyBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        editingId = arguments?.getInt("whiskyId", -1) ?: -1
        val prefillBarcode = arguments?.getString("prefillBarcode")

        binding.seekRemaining.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar, p: Int, fromUser: Boolean) {
                if (fromUser) { binding.etRemaining.setText((p * 5).toString()); binding.spinnerStatus.setSelection(if (p == 0) 2 else if (p < 20) 1 else 0) }
            }
            override fun onStartTrackingTouch(sb: SeekBar) {}
            override fun onStopTrackingTouch(sb: SeekBar) {}
        })
        wireSliders()
        wirePhotoButtons()

        binding.btnScanBarcode.setOnClickListener {
            barcodeLauncher.launch(Intent(requireContext(), BarcodeScanActivity::class.java))
        }
        binding.btnFindBarcode.setOnClickListener {
            if (editingId < 0) {
                lookupBarcode(binding.etBarcode.text.toString().trim())
            } else {
                Snackbar.make(binding.root, "Product lookup is for new bottles only", Snackbar.LENGTH_SHORT).show()
            }
        }

        if (editingId > 0) {
            vm.load(editingId)
            vm.whisky.observe(viewLifecycleOwner) { w ->
                if (w == null) return@observe

                val ctx   = requireContext()
                val store = TokenStore(ctx)
                val url   = store.getServerUrl() ?: ""
                val token = store.getToken() ?: ""
                val currencyCode = store.getCurrencyCode()

                binding.etName.setText(w.name)
                binding.etDistillery.setText(w.distillery)
                binding.etRegion.setText(w.region)
                binding.etAge.setText(w.age)
                binding.etAbv.setText(w.abv?.formatForEdit(1, currencyCode))
                binding.etScore.setText(w.score?.formatForEdit(1, currencyCode))
                binding.etPrice.setText(w.price?.formatForEdit(2, currencyCode))
                binding.etStore.setText(w.store)
                binding.etBarcode.setText(w.barcode)
                binding.etBottleSize.setText(w.bottleSizeMl?.toString())
                binding.etBackups.setText((w.backupCount ?: 0).toString())
                binding.etRemaining.setText(w.remainingPercent?.toString())
                binding.etNose.setText(w.nose)
                binding.etPalate.setText(w.palate)
                binding.etFinish.setText(w.finish)
                binding.etNotes.setText(w.notes)

                val statuses = listOf("stashed", "open", "finished")
                binding.spinnerStatus.setSelection(
                    statuses.indexOf(w.status ?: "stashed").coerceAtLeast(0)
                )
                binding.checkRetired.isChecked = w.retired
                binding.etLastTasted.setText(w.lastTasted ?: "")

                // Index 0 = "— Select —" sentinel; actual flavours start at index 1.
                val flavors = resources.getStringArray(com.whiskywise.app.R.array.flavor_options)
                val flavorIdx = flavors.indexOfFirst { it.equals(w.flavorProfile, ignoreCase = true) }
                binding.spinnerFlavor.setSelection(if (flavorIdx >= 0) flavorIdx else 0)

                setSlider(binding.seekWoody,     binding.tvWoody,     w.radarWoody)
                setSlider(binding.seekSmoky,     binding.tvSmoky,     w.radarSmoky)
                setSlider(binding.seekCereal,    binding.tvCereal,    w.radarCereal)
                setSlider(binding.seekFloral,    binding.tvFloral,    w.radarFloral)
                setSlider(binding.seekFruity,    binding.tvFruity,    w.radarFruity)
                setSlider(binding.seekMedicinal, binding.tvMedicinal, w.radarMedicinal)
                setSlider(binding.seekFiery,     binding.tvFiery,     w.radarFiery)

                // Consume the pending cache-skip slot (set by rotatePhoto) so
                // Glide bypasses its disk cache for only the rotated photo.
                val skipSlot = vm.rotatedSlot.value
                vm.clearRotatedSlot()

                binding.ivPhotoFront.loadWhiskyPhoto(ctx, w.photoFront, url, token, skipCache = skipSlot == "front", updatedAt = w.updatedAt)
                binding.ivPhotoBack.loadWhiskyPhoto(ctx,  w.photoBack,  url, token, skipCache = skipSlot == "back",  updatedAt = w.updatedAt)
                binding.ivPhotoCask.loadWhiskyPhoto(ctx,  w.photoCask,  url, token, skipCache = skipSlot == "cask",  updatedAt = w.updatedAt)

                if (!w.photoFront.isNullOrBlank()) {
                    binding.btnRotateFront.visibility = View.VISIBLE
                    binding.btnDeleteFront.visibility = View.VISIBLE
                }
                if (!w.photoBack.isNullOrBlank()) {
                    binding.btnRotateBack.visibility = View.VISIBLE
                    binding.btnDeleteBack.visibility = View.VISIBLE
                }
                if (!w.photoCask.isNullOrBlank()) {
                    binding.btnRotateCask.visibility = View.VISIBLE
                    binding.btnDeleteCask.visibility = View.VISIBLE
                }
            }
        }

        vm.isLoading.observe(viewLifecycleOwner) {
            binding.progressBar.visibility = if (it) View.VISIBLE else View.GONE
        }
        vm.error.observe(viewLifecycleOwner) { err ->
            if (err != null) {
                Snackbar.make(binding.root, err, Snackbar.LENGTH_LONG).show()
                vm.clearError()
            }
        }
        vm.savedId.observe(viewLifecycleOwner) { savedId ->
            if (savedId == null) return@observe
            finishingSave = true
            binding.btnSave.isEnabled = false
            (requireActivity() as MenuHost).invalidateMenu()
            vm.clearSavedId()
            vm.processPhotos(savedId, uploadQueue.toMap(), deleteQueue.toSet()) {
                findNavController().popBackStack()
            }
        }

        val menuHost: MenuHost = requireActivity()
        menuHost.addMenuProvider(object : MenuProvider {
            override fun onCreateMenu(menu: Menu, menuInflater: MenuInflater) {
                menuInflater.inflate(R.menu.menu_edit_save, menu)
            }
            override fun onPrepareMenu(menu: Menu) {
                menu.findItem(R.id.action_save_edit)?.isEnabled = vm.isLoading.value != true && !finishingSave
            }
            override fun onMenuItemSelected(menuItem: MenuItem): Boolean {
                if (menuItem.itemId != R.id.action_save_edit) return false
                save()
                return true
            }
        }, viewLifecycleOwner, Lifecycle.State.RESUMED)
        vm.isLoading.observe(viewLifecycleOwner) { loading ->
            binding.btnSave.isEnabled = !loading && !finishingSave
            menuHost.invalidateMenu()
        }
        binding.btnSave.setOnClickListener { save() }

        // Pre-fill barcode if we arrived from a "not found" scan prompt
        if (!prefillBarcode.isNullOrBlank() && editingId < 0) {
            binding.etBarcode.setText(prefillBarcode)
            val suggestedName = arguments?.getString("prefillName")
            if (!suggestedName.isNullOrBlank()) {
                applyProduct(
                    BarcodeProduct(
                        name = suggestedName,
                        distillery = arguments?.getString("prefillDistillery"),
                        abv = arguments?.getDouble("prefillAbv")?.takeIf { it > 0 },
                        quantity = arguments?.getString("prefillQuantity"),
                    )
                )
            } else {
                // Deep links from older clients only pass the barcode.
                lookupBarcode(prefillBarcode)
            }
        }

        // Last Tasted — open a DatePickerDialog on tap
        binding.etLastTasted.setOnClickListener {
            val cal = java.util.Calendar.getInstance()
            val existing = binding.etLastTasted.text.toString().trim()
            if (existing.length == 10) {
                try {
                    val parts = existing.split("-")
                    cal.set(parts[0].toInt(), parts[1].toInt() - 1, parts[2].toInt())
                } catch (_: Exception) {}
            }
            android.app.DatePickerDialog(
                requireContext(),
                { _, y, m, d -> binding.etLastTasted.setText("%04d-%02d-%02d".format(y, m + 1, d)) },
                cal.get(java.util.Calendar.YEAR),
                cal.get(java.util.Calendar.MONTH),
                cal.get(java.util.Calendar.DAY_OF_MONTH),
            ).show()
        }
    }

    // ── Barcode product suggestions ───────────────────────────────────────────

    private var latestLookupCode: String? = null
    private val lookupRepository = WhiskyWiseRepository()

    private fun applyProduct(product: BarcodeProduct) {
        if (binding.etBottleSize.text.isNullOrBlank()) {
            val ml = Regex("^([0-9]+)\\s*mL$", RegexOption.IGNORE_CASE).matchEntire(product.quantity.orEmpty())?.groupValues?.get(1)
            if (ml != null) binding.etBottleSize.setText(ml)
        }
        // Catalog entries are suggestions: never overwrite fields the user has typed.
        if (binding.etName.text.isNullOrBlank() && !product.name.isNullOrBlank()) {
            binding.etName.setText(product.name)
        }
        if (binding.etDistillery.text.isNullOrBlank() && !product.distillery.isNullOrBlank()) {
            binding.etDistillery.setText(product.distillery)
        }
        if (binding.etAbv.text.isNullOrBlank() && product.abv != null) {
            binding.etAbv.setText(product.abv.toString())
        }
    }

    private fun lookupBarcode(code: String) {
        if (!code.matches(Regex("[0-9]{8,14}"))) {
            Snackbar.make(binding.root, "Enter an 8–14 digit barcode", Snackbar.LENGTH_SHORT).show()
            return
        }
        latestLookupCode = code
        binding.btnFindBarcode.isEnabled = false
        viewLifecycleOwner.lifecycleScope.launch {
            lookupRepository.barcodeLookup(code).fold(
                onSuccess = { result ->
                    if (_binding == null || latestLookupCode != code ||
                        binding.etBarcode.text.toString().trim() != code) return@fold
                    when {
                        result.found && result.id != null ->
                            Snackbar.make(binding.root, "Already in collection: ${result.name ?: "this bottle"}", Snackbar.LENGTH_LONG).show()
                        result.externalFound && result.product != null -> {
                            applyProduct(result.product)
                            Snackbar.make(binding.root, "Bottle information found — review before saving", Snackbar.LENGTH_LONG).show()
                        }
                        else -> Snackbar.make(binding.root, "No product match — enter details manually", Snackbar.LENGTH_LONG).show()
                    }
                },
                onFailure = {
                    if (_binding != null && latestLookupCode == code) {
                        Snackbar.make(binding.root, "Lookup unavailable — enter details manually", Snackbar.LENGTH_LONG).show()
                    }
                },
            )
            if (_binding != null && latestLookupCode == code) binding.btnFindBarcode.isEnabled = true
        }
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    private fun wireSliders() {
        fun wire(seek: SeekBar, label: TextView) {
            seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar, p: Int, fromUser: Boolean) { label.text = p.toString() }
                override fun onStartTrackingTouch(sb: SeekBar) {}
                override fun onStopTrackingTouch(sb: SeekBar) {}
            })
        }
        wire(binding.seekWoody,     binding.tvWoody)
        wire(binding.seekSmoky,     binding.tvSmoky)
        wire(binding.seekCereal,    binding.tvCereal)
        wire(binding.seekFloral,    binding.tvFloral)
        wire(binding.seekFruity,    binding.tvFruity)
        wire(binding.seekMedicinal, binding.tvMedicinal)
        wire(binding.seekFiery,     binding.tvFiery)
    }

    private fun wirePhotoButtons() {
        fun pick(slot: String)   { showPhotoSourceDialog(slot) }
        fun rotate(slot: String) {
            if (editingId > 0) vm.rotatePhoto(editingId, slot)
        }
        fun remove(slot: String, iv: ImageView, rotateBtn: MaterialButton, deleteBtn: MaterialButton) {
            deleteQueue.add(slot)
            uploadQueue.remove(slot)
            iv.setImageResource(R.drawable.ic_whisky_placeholder)
            rotateBtn.visibility = View.GONE
            deleteBtn.visibility = View.GONE
        }

        binding.btnPickFront.setOnClickListener    { pick("front") }
        binding.btnPickBack.setOnClickListener     { pick("back") }
        binding.btnPickCask.setOnClickListener     { pick("cask") }

        binding.btnRotateFront.setOnClickListener  { rotate("front") }
        binding.btnRotateBack.setOnClickListener   { rotate("back") }
        binding.btnRotateCask.setOnClickListener   { rotate("cask") }

        binding.btnDeleteFront.setOnClickListener  { remove("front", binding.ivPhotoFront, binding.btnRotateFront, binding.btnDeleteFront) }
        binding.btnDeleteBack.setOnClickListener   { remove("back",  binding.ivPhotoBack,  binding.btnRotateBack,  binding.btnDeleteBack) }
        binding.btnDeleteCask.setOnClickListener   { remove("cask",  binding.ivPhotoCask,  binding.btnRotateCask,  binding.btnDeleteCask) }
    }

    private fun showPhotoSourceDialog(slot: String) {
        val options = arrayOf("📷  Take photo", "🖼️  Choose from gallery")
        android.app.AlertDialog.Builder(requireContext())
            .setTitle("Add photo")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> requestCameraAndLaunch(slot)
                    1 -> launchGallery(slot)
                }
            }
            .show()
    }

    private fun requestCameraAndLaunch(slot: String) {
        when {
            ContextCompat.checkSelfPermission(requireContext(), Manifest.permission.CAMERA)
                    == PackageManager.PERMISSION_GRANTED -> launchCamera(slot)
            else -> {
                pendingCameraSlot = slot
                cameraPermission.launch(Manifest.permission.CAMERA)
            }
        }
    }

    private fun launchCamera(slot: String) {
        pendingSlot = slot
        val tmp = File(requireContext().cacheDir, "camera_capture_${slot}_${System.currentTimeMillis()}.jpg")
        val uri = FileProvider.getUriForFile(
            requireContext(),
            "${requireContext().packageName}.fileprovider",
            tmp
        )
        cameraOutputUri = uri
        cameraPicker.launch(uri)
    }

    private fun launchGallery(slot: String) {
        pendingSlot = slot
        galleryPicker.launch("image/*")
    }

    private fun handlePickedUri(uri: Uri, slot: String) {
        val tmp = uriToTempFile(uri, slot) ?: return
        uploadQueue[slot] = tmp
        deleteQueue.remove(slot)
        previewFromUri(slot, uri)
        when (slot) {
            "front" -> binding.btnDeleteFront.visibility = View.VISIBLE
            "back"  -> binding.btnDeleteBack.visibility  = View.VISIBLE
            "cask"  -> binding.btnDeleteCask.visibility  = View.VISIBLE
        }
    }

    private fun setSlider(seek: SeekBar, label: TextView, value: Int) {
        seek.progress = value.coerceIn(0, 5)
        label.text    = seek.progress.toString()
    }

    private fun previewFromUri(slot: String, uri: Uri) {
        val iv = when (slot) {
            "front" -> binding.ivPhotoFront
            "back"  -> binding.ivPhotoBack
            "cask"  -> binding.ivPhotoCask
            else    -> return
        }
        iv.setImageURI(uri)
    }

    private fun uriToTempFile(uri: Uri, slot: String): File? = try {
        val tmp = File(requireContext().cacheDir, "photo_${slot}_${System.currentTimeMillis()}.jpg")
        requireContext().contentResolver.openInputStream(uri)
            ?.use { input -> FileOutputStream(tmp).use { input.copyTo(it) } }
        tmp
    } catch (e: Exception) {
        Snackbar.make(binding.root, "Could not read image: ${e.message}", Snackbar.LENGTH_SHORT).show()
        null
    }

    private fun save() {
        if (vm.isLoading.value == true || finishingSave) return
        val name = binding.etName.text.toString().trim()
        if (name.isBlank()) { binding.etName.error = "Required"; return }

        val statuses = listOf("stashed", "open", "finished")
        val size = binding.etBottleSize.text.toString().trim()
        val level = binding.etRemaining.text.toString().trim()
        if (size.isNotEmpty() && size.toIntOrNull()?.let { it in 1..100000 } != true) {
            binding.etBottleSize.error = "Enter a valid size in mL"; return
        }
        if (level.isNotEmpty() && level.toIntOrNull()?.let { it in 0..100 } != true) {
            binding.etRemaining.error = "Enter 0–100"; return
        }
        val backups = binding.etBackups.text.toString().trim().toIntOrNull()
        if (backups == null || backups !in 0..100000) { binding.etBackups.error = "Enter a valid backup count"; return }
        val req = WhiskyRequest(
            backupCount = backups,
            bottleSizeMl = size.toIntOrNull(),
            remainingPercent = level.toIntOrNull(),
            name           = name,
            distillery     = binding.etDistillery.text.toString().trim().ifBlank { null },
            region         = binding.etRegion.text.toString().trim().ifBlank { null },
            age            = binding.etAge.text.toString().trim().ifBlank { null },
            abv            = binding.etAbv.text.toString().replace(',', '.').toDoubleOrNull(),
            score          = binding.etScore.text.toString().replace(',', '.').toDoubleOrNull(),
            price          = binding.etPrice.text.toString().replace(',', '.').toDoubleOrNull(),
            store          = binding.etStore.text.toString().trim().ifBlank { null },
            barcode        = binding.etBarcode.text.toString().trim().ifBlank { null },
            nose           = binding.etNose.text.toString().trim().ifBlank { null },
            palate         = binding.etPalate.text.toString().trim().ifBlank { null },
            finish         = binding.etFinish.text.toString().trim().ifBlank { null },
            notes          = binding.etNotes.text.toString().trim().ifBlank { null },
            status         = statuses[binding.spinnerStatus.selectedItemPosition],
            retired        = binding.checkRetired.isChecked,
            lastTasted     = binding.etLastTasted.text.toString().trim().ifBlank { null },
            flavorProfile  = binding.spinnerFlavor.selectedItem
                                 .toString()
                                 .takeUnless { it.startsWith("—") },
            radarWoody     = binding.seekWoody.progress,
            radarSmoky     = binding.seekSmoky.progress,
            radarCereal    = binding.seekCereal.progress,
            radarFloral    = binding.seekFloral.progress,
            radarFruity    = binding.seekFruity.progress,
            radarMedicinal = binding.seekMedicinal.progress,
            radarFiery     = binding.seekFiery.progress,
        )

        if (editingId > 0) vm.update(editingId, req) else vm.create(req)
    }

    override fun onDestroyView() { super.onDestroyView(); _binding = null }
}
