package com.winiks.posprint

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.print.PrintManager
import android.provider.Settings
import android.widget.SeekBar
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.winiks.posprint.databinding.ActivityMainBinding

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var prefs: SharedPreferences

    companion object {
        private const val REQ_BT_PERMS = 101
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setResult(RESULT_OK)

        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        prefs = WiniksPrintService.getAppPrefs(this)

        checkPermissions()
        loadPreferences()
        setupListeners()
        updateServiceStatus()
        handleDeepLink(intent)
    }

    override fun onResume() {
        super.onResume()
        updateServiceStatus()
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleDeepLink(intent)
    }

    private fun handleDeepLink(intent: Intent?) {
        val uri = intent?.data ?: return
        val scheme = uri.scheme ?: return
        if (scheme == "winiksprint" || scheme == "rawbt") {
            val mac = prefs.getString(WiniksPrintService.KEY_MAC, "") ?: ""
            if (mac.isBlank()) {
                Toast.makeText(this, "WINIKS Print: Please select a preferred Bluetooth printer first", Toast.LENGTH_LONG).show()
                return
            }

            var rawBase64 = uri.getQueryParameter("base64")
            if (rawBase64.isNullOrBlank()) {
                val ssp = uri.schemeSpecificPart ?: ""
                if (ssp.startsWith("base64,")) {
                    rawBase64 = ssp.removePrefix("base64,")
                } else if (ssp.startsWith("//base64,")) {
                    rawBase64 = ssp.removePrefix("//base64,")
                } else if (ssp.contains("base64=")) {
                    rawBase64 = ssp.substringAfter("base64=").substringBefore("&")
                }
            }
            val rawText = uri.getQueryParameter("text")

            Toast.makeText(this, "WINIKS Direct Print: Sending to printer...", Toast.LENGTH_SHORT).show()

            Thread {
                val bytes: ByteArray = when {
                    !rawBase64.isNullOrBlank() -> {
                        try {
                            val decoded = android.util.Base64.decode(rawBase64, android.util.Base64.DEFAULT)
                            val bmp = android.graphics.BitmapFactory.decodeByteArray(decoded, 0, decoded.size)
                            if (bmp != null) {
                                val paperSize = prefs.getString(WiniksPrintService.KEY_SIZE, "80") ?: "80"
                                val widthDots = if (paperSize == "58") 384 else 576
                                val raster = EscPosHelper.bitmapToEscPosRaster(bmp, widthDots)
                                bmp.recycle()
                                raster
                            } else {
                                decoded
                            }
                        } catch (e: Exception) {
                            null
                        }
                    }
                    !rawText.isNullOrBlank() -> {
                        rawText.toByteArray(Charsets.UTF_8)
                    }
                    else -> null
                } ?: run {
                    val paperSize = prefs.getString(WiniksPrintService.KEY_SIZE, "80") ?: "80"
                    val widthDots = if (paperSize == "58") 384 else 576
                    val testBitmap = EscPosHelper.createTestReceiptBitmap(widthDots)
                    val raster = EscPosHelper.bitmapToEscPosRaster(testBitmap, widthDots)
                    val feed = EscPosHelper.feedLines(2)
                    val cut = EscPosHelper.FULL_CUT
                    raster + feed + cut
                }

                val autoCut = prefs.getBoolean(WiniksPrintService.KEY_AUTO_CUT, true)
                val feedLines = prefs.getInt(WiniksPrintService.KEY_FEED_LINES, 2)
                val finalPayload = bytes + EscPosHelper.feedLines(feedLines) + (if (autoCut) EscPosHelper.FULL_CUT else byteArrayOf())

                val success = BluetoothPrintManager.sendBytesToPrinter(this, mac, finalPayload, 2000)

                runOnUiThread {
                    if (success) {
                        Toast.makeText(this, "WINIKS Direct Print: Success!", Toast.LENGTH_SHORT).show()
                        finish()
                    } else {
                        Toast.makeText(this, "WINIKS Direct Print: Bluetooth failed. Ensure printer is ON.", Toast.LENGTH_LONG).show()
                    }
                }
            }.start()
        }
    }

    private fun checkPermissions() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val perms = arrayOf(
                Manifest.permission.BLUETOOTH_CONNECT,
                Manifest.permission.BLUETOOTH_SCAN
            )
            val missing = perms.filter {
                ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
            }
            if (missing.isNotEmpty()) {
                ActivityCompat.requestPermissions(this, missing.toTypedArray(), REQ_BT_PERMS)
            }
        } else {
            val perms = arrayOf(
                Manifest.permission.ACCESS_FINE_LOCATION
            )
            val missing = perms.filter {
                ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
            }
            if (missing.isNotEmpty()) {
                ActivityCompat.requestPermissions(this, missing.toTypedArray(), REQ_BT_PERMS)
            }
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_BT_PERMS) {
            val allGranted = grantResults.isNotEmpty() && grantResults.all { it == PackageManager.PERMISSION_GRANTED }
            if (allGranted) {
                Toast.makeText(this, "✅ ब्लूटूथ परवानगी मंजूर झाली!", Toast.LENGTH_SHORT).show()
                loadPreferences()
            } else {
                Toast.makeText(this, "⚠️ प्रिंट करण्यासाठी ब्लूटूथ परवानगी आवश्यक आहे. कृपया सेटिंग्जमध्ये जाऊन परवानगी द्या.", Toast.LENGTH_LONG).show()
            }
        }
    }

    @SuppressLint("SetTextI18n")
    private fun loadPreferences() {
        val mac = prefs.getString(WiniksPrintService.KEY_MAC, "") ?: ""
        val name = prefs.getString(WiniksPrintService.KEY_NAME, "") ?: ""

        if (mac.isNotBlank()) {
            binding.tvPrinterStatus.text = "Connected: $name ($mac)"
            binding.tvPrinterStatus.setTextColor(ContextCompat.getColor(this, R.color.text_accent))
        } else {
            binding.tvPrinterStatus.text = "Status: No Printer Selected"
            binding.tvPrinterStatus.setTextColor(ContextCompat.getColor(this, R.color.text_secondary))
        }

        when (prefs.getString(WiniksPrintService.KEY_SIZE, "80")) {
            "58" -> binding.rb58mm.isChecked = true
            else -> binding.rb80mm.isChecked = true
        }

        binding.switchAutoCut.isChecked = prefs.getBoolean(WiniksPrintService.KEY_AUTO_CUT, true)
        binding.switchCashDrawer.isChecked = prefs.getBoolean(WiniksPrintService.KEY_CASH_DRAWER, false)

        val feedLines = prefs.getInt(WiniksPrintService.KEY_FEED_LINES, 2)
        binding.sbFeedLines.progress = feedLines
        binding.tvFeedLines.text = "Blank Lines to Feed before Cut: $feedLines"

        val scale = prefs.getInt(WiniksPrintService.KEY_SCALE, 100)
        binding.sbWidthScale.progress = scale - 80 // 80..110 mapped to 0..30
        binding.tvWidthScale.text = "Width Scale: $scale%"
    }

    @SuppressLint("MissingPermission", "SetTextI18n")
    private fun setupListeners() {
        binding.btnSetPrinter.setOnClickListener {
            val adapter = BluetoothAdapter.getDefaultAdapter()
            if (adapter == null) {
                Toast.makeText(this, "Bluetooth not supported on this device", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            if (!adapter.isEnabled) {
                Toast.makeText(this, "Please enable Bluetooth first", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }

            val pairedDevices: Set<BluetoothDevice> = adapter.bondedDevices ?: emptySet()
            if (pairedDevices.isEmpty()) {
                Toast.makeText(this, "No paired Bluetooth devices found. Pair printer in Android Bluetooth settings first.", Toast.LENGTH_LONG).show()
                return@setOnClickListener
            }

            val deviceNames = pairedDevices.map { "${it.name ?: "Unknown"} (${it.address})" }.toTypedArray()
            val deviceMacs = pairedDevices.map { it.address }.toTypedArray()

            AlertDialog.Builder(this)
                .setTitle("Select Preferred Thermal Printer")
                .setItems(deviceNames) { _, which ->
                    val selectedName = pairedDevices.elementAt(which).name ?: "Thermal POS"
                    val selectedMac = deviceMacs[which]

                    prefs.edit()
                        .putString(WiniksPrintService.KEY_MAC, selectedMac)
                        .putString(WiniksPrintService.KEY_NAME, selectedName)
                        .apply()

                    binding.tvPrinterStatus.text = "Connected: $selectedName ($selectedMac)"
                    binding.tvPrinterStatus.setTextColor(ContextCompat.getColor(this, R.color.text_accent))
                    Toast.makeText(this, "Printer set: $selectedName", Toast.LENGTH_SHORT).show()
                }
                .setNegativeButton("Cancel", null)
                .show()
        }

        binding.rgPaperSize.setOnCheckedChangeListener { _, checkedId ->
            val size = if (checkedId == R.id.rb58mm) "58" else "80"
            prefs.edit().putString(WiniksPrintService.KEY_SIZE, size).apply()
        }

        binding.switchAutoCut.setOnCheckedChangeListener { _, isChecked ->
            prefs.edit().putBoolean(WiniksPrintService.KEY_AUTO_CUT, isChecked).apply()
        }

        binding.switchCashDrawer.setOnCheckedChangeListener { _, isChecked ->
            prefs.edit().putBoolean(WiniksPrintService.KEY_CASH_DRAWER, isChecked).apply()
        }

        binding.sbFeedLines.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                val lines = progress.coerceAtLeast(1)
                binding.tvFeedLines.text = "Blank Lines to Feed before Cut: $lines"
                prefs.edit().putInt(WiniksPrintService.KEY_FEED_LINES, lines).apply()
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })

        binding.sbWidthScale.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                val scale = 80 + progress // 80% to 110%
                binding.tvWidthScale.text = "Width Scale: $scale%"
                prefs.edit().putInt(WiniksPrintService.KEY_SCALE, scale).apply()
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })

        binding.btnTestPrint.setOnClickListener {
            val mac = prefs.getString(WiniksPrintService.KEY_MAC, "") ?: ""
            if (mac.isBlank()) {
                Toast.makeText(this, "Please select a preferred printer first", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }

            val paperSize = prefs.getString(WiniksPrintService.KEY_SIZE, "80") ?: "80"
            val widthDots = if (paperSize == "58") 384 else 576
            val autoCut = prefs.getBoolean(WiniksPrintService.KEY_AUTO_CUT, true)
            val feedLines = prefs.getInt(WiniksPrintService.KEY_FEED_LINES, 2)

            Toast.makeText(this, "Sending test print to printer...", Toast.LENGTH_SHORT).show()

            Thread {
                val testBitmap = EscPosHelper.createTestReceiptBitmap(widthDots)
                val raster = EscPosHelper.bitmapToEscPosRaster(testBitmap, widthDots)
                val feed = EscPosHelper.feedLines(feedLines)
                val cut = if (autoCut) EscPosHelper.FULL_CUT else byteArrayOf()

                val payload = raster + feed + cut
                val success = BluetoothPrintManager.sendBytesToPrinter(this, mac, payload, 2000)

                runOnUiThread {
                    if (success) {
                        Toast.makeText(this, "Test Print Sent Successfully! Check Printer.", Toast.LENGTH_LONG).show()
                    } else {
                        Toast.makeText(this, "Print Failed. Ensure Bluetooth is ON and printer is near.", Toast.LENGTH_LONG).show()
                    }
                }
            }.start()
        }

        binding.btnOpenSettings.setOnClickListener {
            if (isPrintServiceEnabled()) {
                Toast.makeText(this, "✅ WINIKS Print Service is active! Ready to print from ERP.", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }

            val isXiaomi = Build.MANUFACTURER.equals("Xiaomi", ignoreCase = true) ||
                    Build.MANUFACTURER.equals("Redmi", ignoreCase = true) ||
                    Build.MANUFACTURER.equals("POCO", ignoreCase = true)

            if (isXiaomi) {
                AlertDialog.Builder(this)
                    .setTitle("Enable WINIKS Print Service")
                    .setMessage("In Xiaomi / HyperOS Settings:\n\n1. Tap 'Open Settings' below\n2. Go to 'Connection & sharing' (or 'More connections')\n3. Tap 'Printing'\n4. Select 'WINIKS Thermal POS Service' and turn it ON.")
                    .setPositiveButton("Open Settings") { _, _ ->
                        try {
                            startActivity(Intent(Settings.ACTION_SETTINGS))
                        } catch (_: Exception) {
                            Toast.makeText(this, "Open phone Settings -> Connection & sharing -> Printing", Toast.LENGTH_LONG).show()
                        }
                    }
                    .setNegativeButton("Cancel", null)
                    .show()
            } else {
                try {
                    startActivity(Intent(Settings.ACTION_PRINT_SETTINGS))
                } catch (_: Exception) {
                    try {
                        startActivity(Intent(Settings.ACTION_SETTINGS))
                    } catch (_: Exception) {
                        Toast.makeText(this, "Go to Settings -> Printing to manage print services.", Toast.LENGTH_LONG).show()
                    }
                }
            }
        }
    }

    private fun isPrintServiceEnabled(): Boolean {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val pm = getSystemService(Context.PRINT_SERVICE) as? PrintManager
                pm?.isPrintServiceEnabled(ComponentName(this, WiniksPrintService::class.java)) ?: false
            } else {
                val enabled = Settings.Secure.getString(contentResolver, "enabled_print_services") ?: ""
                enabled.contains(packageName)
            }
        } catch (_: Exception) {
            false
        }
    }

    @SuppressLint("SetTextI18n")
    private fun updateServiceStatus() {
        val active = isPrintServiceEnabled()
        if (active) {
            binding.btnOpenSettings.text = "✅ Print Service is Active & Ready"
            binding.btnOpenSettings.backgroundTintList = ColorStateList.valueOf(Color.parseColor("#10B981"))
        } else {
            binding.btnOpenSettings.text = "Enable in Android Settings"
            binding.btnOpenSettings.backgroundTintList = ColorStateList.valueOf(Color.parseColor("#059669"))
        }
    }
}
