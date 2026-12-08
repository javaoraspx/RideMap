package com.hello.ridemap

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.hello.ridemap.databinding.ActivitySettingsBinding
import com.hello.ridemap.util.AmapKeyStore
import com.hello.ridemap.util.SignatureUtils

class SettingsActivity : AppCompatActivity() {

    private lateinit var binding: ActivitySettingsBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivitySettingsBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.editKey.setText(AmapKeyStore.get(this))
        binding.tvPackage.text = packageName
        binding.tvSha1.text = SignatureUtils.getSha1(this)

        binding.btnBack.setOnClickListener { finish() }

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
}
