package com.hello.ridemap

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.hello.ridemap.databinding.ActivitySettingsBinding
import com.hello.ridemap.util.AmapKeyStore
import com.hello.ridemap.util.AppPrefs
import com.hello.ridemap.util.SignatureUtils
import com.hello.ridemap.util.checkForUpdate
import com.hello.ridemap.util.downloadApk
import com.hello.ridemap.util.isNewerVersion
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class SettingsActivity : AppCompatActivity() {

    private lateinit var binding: ActivitySettingsBinding
    private var currentVersion = "1.0.0"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivitySettingsBinding.inflate(layoutInflater)
        setContentView(binding.root)

        currentVersion = try {
            @Suppress("DEPRECATION")
            packageManager.getPackageInfo(packageName, 0).versionName ?: "1.0.0"
        } catch (_: Exception) {
            "1.0.0"
        }
        binding.tvVersion.text = getString(R.string.current_version, currentVersion)

        binding.editKey.setText(AmapKeyStore.get(this))
        binding.tvPackage.text = packageName
        binding.tvSha1.text = SignatureUtils.getSha1(this)

        binding.switchOverview.isChecked = AppPrefs.showOverview(this)
        binding.switchOverview.setOnCheckedChangeListener { _, checked ->
            AppPrefs.setShowOverview(this, checked)
        }

        binding.btnBack.setOnClickListener { finish() }
        binding.btnCheckUpdate.setOnClickListener { checkUpdate() }

        binding.btnSave.setOnClickListener {
            val key = binding.editKey.text?.toString().orEmpty()
            if (key.isBlank()) {
                Toast.makeText(this, "请输入高德 Key", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            AmapKeyStore.save(this, key)
            Toast.makeText(this, R.string.key_saved_restart, Toast.LENGTH_LONG).show()
            // Key 需在组件创建前应用，保存后重启最稳妥
            val intent = baseContext.packageManager.getLaunchIntentForPackage(packageName)?.apply {
                addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (intent != null) {
                startActivity(intent)
                finishAffinity()
            }
        }

        binding.btnCopyPackage.setOnClickListener { copyToClipboard(packageName) }
        binding.btnCopySha1.setOnClickListener { copyToClipboard(binding.tvSha1.text.toString()) }
    }

    private fun copyToClipboard(text: String) {
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("RideMap", text))
        Toast.makeText(this, R.string.copied, Toast.LENGTH_SHORT).show()
    }

    private fun checkUpdate() {
        binding.btnCheckUpdate.isEnabled = false
        binding.btnCheckUpdate.text = getString(R.string.checking_update)
        lifecycleScope.launch {
            val update = checkForUpdate()
            withContext(kotlinx.coroutines.Dispatchers.Main) {
                binding.btnCheckUpdate.isEnabled = true
                binding.btnCheckUpdate.text = getString(R.string.btn_check_update)
                if (update == null) {
                    Toast.makeText(this@SettingsActivity, R.string.update_check_failed, Toast.LENGTH_SHORT).show()
                    return@withContext
                }
                if (isNewerVersion(update.versionName, currentVersion)) {
                    AlertDialog.Builder(this@SettingsActivity)
                        .setTitle(getString(R.string.update_available, update.tag))
                        .setMessage(update.notes.ifBlank { "发现新版本，是否下载安装？" })
                        .setPositiveButton(R.string.update_confirm) { _, _ ->
                            ensureInstallPermission()
                            downloadApk(this@SettingsActivity, update)
                        }
                        .setNegativeButton(android.R.string.cancel, null)
                        .show()
                } else {
                    Toast.makeText(this@SettingsActivity, R.string.update_latest, Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun ensureInstallPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !packageManager.canRequestPackageInstalls()) {
            Toast.makeText(this, R.string.need_install_permission, Toast.LENGTH_LONG).show()
            startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName")))
        }
    }
}
