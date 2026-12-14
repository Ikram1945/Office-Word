package com.ikram.office

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.ListView
import androidx.appcompat.app.AppCompatActivity

class MainActivity : AppCompatActivity() {

    private lateinit var listRecent: ListView
    private var recent: MutableList<Pair<String, String>> = mutableListOf() // uri, nama

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        listRecent = findViewById(R.id.listRecent)

        findViewById<Button>(R.id.btnOpen).setOnClickListener {
            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
            }
            startActivityForResult(intent, REQUEST_OPEN)
        }
        findViewById<Button>(R.id.btnNew).setOnClickListener {
            openEditor(null, "Dokumen baru.docx")
        }
        listRecent.setOnItemClickListener { _, _, position, _ ->
            val (uri, name) = recent[position]
            openEditor(uri, name)
        }
        loadRecent()

        // Dibuka dari file manager lewat intent VIEW.
        if (intent?.action == Intent.ACTION_VIEW) {
            intent.data?.let { uri ->
                openEditor(uri.toString(), queryName(uri) ?: "Dokumen.docx")
            }
        }
    }

    private fun openEditor(uri: String?, name: String) {
        val intent = Intent(this, EditorActivity::class.java)
        intent.putExtra(EditorActivity.EXTRA_URI, uri)
        intent.putExtra(EditorActivity.EXTRA_NAME, name)
        startActivity(intent)
    }

    private fun loadRecent() {
        val prefs = getSharedPreferences("recent", MODE_PRIVATE)
        val raw = prefs.getString("list", "") ?: ""
        recent = raw.split("\n").filter { it.contains("|") }.map {
            val parts = it.split("|", limit = 2)
            parts[0] to parts[1]
        }.toMutableList()
        listRecent.adapter = ArrayAdapter(
            this, android.R.layout.simple_list_item_1, recent.map { it.second }
        )
    }

    private fun remember(uri: String, name: String) {
        recent.removeAll { it.first == uri }
        recent.add(0, uri to name)
        if (recent.size > 20) recent = recent.take(20).toMutableList()
        getSharedPreferences("recent", MODE_PRIVATE).edit()
            .putString("list", recent.joinToString("\n") { "${it.first}|${it.second}" })
            .apply()
        loadRecent()
    }

    private fun queryName(uri: Uri): String? {
        contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (index >= 0 && cursor.moveToFirst()) return cursor.getString(index)
        }
        return uri.lastPathSegment
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQUEST_OPEN || resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        try {
            contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (_: SecurityException) {
        }
        val name = queryName(uri) ?: "Dokumen.docx"
        remember(uri.toString(), name)
        openEditor(uri.toString(), name)
    }

    companion object {
        private const val REQUEST_OPEN = 1
    }
}
