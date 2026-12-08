package com.example.phoneclaude

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import android.text.InputType
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.util.Base64
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicBoolean

class MainActivity : Activity() {

    private lateinit var prefs: SharedPreferences
    private lateinit var transcript: TextView
    private lateinit var scroll: ScrollView
    private lateinit var input: EditText
    private lateinit var sendButton: Button

    private var messages = JSONArray()
    @Volatile private var busy = false
    private var permissionDialog: AlertDialog? = null

    private val root: File get() = Environment.getExternalStorageDirectory()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = getSharedPreferences("settings", MODE_PRIVATE)

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(12), dp(12), dp(12))
        }

        val bar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        bar.addView(TextView(this).apply {
            text = "Phone Claude"
            textSize = 20f
            setTypeface(typeface, Typeface.BOLD)
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        bar.addView(Button(this).apply {
            text = "New chat"
            setOnClickListener { newChat() }
        })
        bar.addView(Button(this).apply {
            text = "Settings"
            setOnClickListener { showSettings() }
        })
        layout.addView(bar)

        transcript = TextView(this).apply {
            textSize = 15f
            setTextIsSelectable(true)
            setPadding(0, dp(8), 0, dp(8))
        }
        scroll = ScrollView(this).apply { addView(transcript) }
        layout.addView(scroll, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))

        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        input = EditText(this).apply {
            hint = "Ask about your files…"
            inputType = InputType.TYPE_CLASS_TEXT or
                InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            maxLines = 5
        }
        row.addView(input, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        sendButton = Button(this).apply {
            text = "Send"
            setOnClickListener { send() }
        }
        row.addView(sendButton)
        layout.addView(row)

        setContentView(layout)
        newChat()
    }

    override fun onResume() {
        super.onResume()
        if (!Environment.isExternalStorageManager()) {
            askForFileAccess()
        } else {
            permissionDialog?.dismiss()
            if (apiKey().isBlank()) showSettings()
        }
    }

    private fun askForFileAccess() {
        if (permissionDialog?.isShowing == true) return
        permissionDialog = AlertDialog.Builder(this)
            .setTitle("Allow access to your files")
            .setMessage("Phone Claude needs \"All files access\" to look through your phone's storage. " +
                "On the next screen, turn on \"Allow access to manage all files\", then come back.")
            .setPositiveButton("Open settings") { _, _ ->
                try {
                    startActivity(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                        Uri.parse("package:$packageName")))
                } catch (e: Exception) {
                    startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
                }
            }
            .setNegativeButton("Not now", null)
            .show()
    }

    private fun showSettings() {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
        }
        val keyField = EditText(this).apply {
            hint = "Anthropic API key (sk-ant-…)"
            setText(apiKey())
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        val modelField = EditText(this).apply {
            hint = "Model"
            setText(model())
            inputType = InputType.TYPE_CLASS_TEXT
        }
        box.addView(TextView(this).apply { text = "API key" })
        box.addView(keyField)
        box.addView(TextView(this).apply { text = "Model" })
        box.addView(modelField)

        AlertDialog.Builder(this)
            .setTitle("Settings")
            .setView(box)
            .setPositiveButton("Save") { _, _ ->
                prefs.edit()
                    .putString("api_key", keyField.text.toString().trim())
                    .putString("model", modelField.text.toString().trim().ifBlank { DEFAULT_MODEL })
                    .apply()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun apiKey() = prefs.getString("api_key", "") ?: ""
    private fun model() = prefs.getString("model", DEFAULT_MODEL) ?: DEFAULT_MODEL

    private fun newChat() {
        if (busy) return
        messages = JSONArray()
        transcript.text = ""
        addLine("Phone Claude", "Ask me to look through your phone. For example:\n" +
            "• What's taking up space in my Download folder?\n" +
            "• Find PDFs with \"invoice\" in the name\n" +
            "• Describe my most recent photos in DCIM/Camera", COLOR_NOTE)
    }

    private fun setBusy(value: Boolean) {
        busy = value
        sendButton.isEnabled = !value
        sendButton.text = if (value) "…" else "Send"
    }

    private fun addLine(label: String, body: String, color: Int) = runOnUiThread {
        val head = SpannableString("$label\n")
        head.setSpan(StyleSpan(Typeface.BOLD), 0, label.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        head.setSpan(ForegroundColorSpan(color), 0, label.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        transcript.append(head)
        transcript.append(body.trim() + "\n\n")
        scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun send() {
        val text = input.text.toString().trim()
        if (text.isEmpty() || busy) return
        val key = apiKey()
        if (key.isBlank()) { showSettings(); return }

        input.setText("")
        addLine("You", text, COLOR_YOU)
        val historyBefore = messages.length()
        messages.put(JSONObject().put("role", "user").put("content", text))
        setBusy(true)

        Thread {
            try {
                runConversation(key)
            } catch (e: Exception) {
                while (messages.length() > historyBefore) messages.remove(messages.length() - 1)
                addLine("Error", (e.message ?: e.toString()) + "\n(That message wasn't kept, so try again.)", COLOR_ERROR)
            } finally {
                runOnUiThread { setBusy(false) }
            }
        }.start()
    }

    private fun runConversation(key: String) {
        repeat(MAX_STEPS) {
            val response = callClaude(key)
            val content = response.getJSONArray("content")
            messages.put(JSONObject().put("role", "assistant").put("content", content))

            val results = JSONArray()
            for (i in 0 until content.length()) {
                val block = content.getJSONObject(i)
                when (block.optString("type")) {
                    "text" -> addLine("Claude", block.getString("text"), COLOR_CLAUDE)
                    "tool_use" -> {
                        val name = block.getString("name")
                        val args = block.optJSONObject("input") ?: JSONObject()
                        addLine("🔧 $name", describeArgs(args), COLOR_NOTE)
                        val out = try {
                            runTool(name, args)
                        } catch (e: Exception) {
                            ToolOut(e.message ?: e.toString(), true)
                        }
                        val result = JSONObject()
                            .put("type", "tool_result")
                            .put("tool_use_id", block.getString("id"))
                            .put("content", out.content)
                        if (out.isError) result.put("is_error", true)
                        results.put(result)
                    }
                }
            }
            if (results.length() == 0) return
            messages.put(JSONObject().put("role", "user").put("content", results))
        }
        addLine("Note", "Stopped after $MAX_STEPS steps. Send another message to continue.", COLOR_NOTE)
    }

    private fun callClaude(key: String): JSONObject {
        val body = JSONObject()
            .put("model", model())
            .put("max_tokens", 4096)
            .put("system", systemPrompt())
            .put("tools", TOOLS)
            .put("messages", messages)
            .toString()
            .toByteArray()

        var attempt = 0
        while (true) {
            attempt++
            val conn = URL("https://api.anthropic.com/v1/messages").openConnection() as HttpURLConnection
            conn.requestMethod = "POST"
            conn.doOutput = true
            conn.connectTimeout = 30_000
            conn.readTimeout = 180_000
            conn.setRequestProperty("x-api-key", key)
            conn.setRequestProperty("anthropic-version", "2023-06-01")
            conn.setRequestProperty("content-type", "application/json")
            conn.outputStream.use { it.write(body) }

            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() } ?: ""
            conn.disconnect()

            if (code in 200..299) return JSONObject(text)
            val retryable = code == 429 || code == 529 || code >= 500
            if (retryable && attempt < 3) {
                Thread.sleep(3000L * attempt)
                continue
            }
            val message = try {
                JSONObject(text).getJSONObject("error").getString("message")
            } catch (e: Exception) { text.take(300) }
            throw Exception("API error $code: $message")
        }
    }

    private fun systemPrompt() = """
        You are Claude, running inside an Android app on the user's Samsung Galaxy phone.
        You have tools to browse and work with the phone's shared storage, whose root is ${root.absolutePath}.
        Common folders: DCIM/Camera (camera photos), Pictures, Pictures/Screenshots, Download, Documents, Music, Movies.
        Relative paths are resolved from the storage root. Use the tools to look before you answer,
        and keep replies short, because the user reads them on a phone screen.
        Writing, moving and creating files ask the user for approval first; there is no delete tool.
        Today's date is ${SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())}.
    """.trimIndent()

    private fun describeArgs(args: JSONObject): String {
        val parts = mutableListOf<String>()
        for (k in args.keys()) {
            var v = args.opt(k).toString()
            if (v.length > 80) v = v.take(80) + "…"
            parts.add("$k: $v")
        }
        return parts.joinToString("\n")
    }

    private class ToolOut(val content: Any, val isError: Boolean = false)

    private fun resolve(path: String): File {
        val p = path.trim()
        return if (p.startsWith("/")) File(p) else File(root, p)
    }

    private fun runTool(name: String, args: JSONObject): ToolOut {
        if (!Environment.isExternalStorageManager()) {
            runOnUiThread { askForFileAccess() }
            return ToolOut("File access isn't allowed yet. Ask the user to grant \"All files access\".", true)
        }
        return when (name) {
            "list_directory" -> listDirectory(resolve(args.optString("path", "")))
            "search_files" -> searchFiles(resolve(args.optString("path", "")), args.getString("query"))
            "read_text_file" -> readTextFile(resolve(args.getString("path")))
            "view_image" -> viewImage(resolve(args.getString("path")))
            "write_text_file" -> writeTextFile(resolve(args.getString("path")), args.getString("content"))
            "create_folder" -> createFolder(resolve(args.getString("path")))
            "move_file" -> moveFile(resolve(args.getString("from")), resolve(args.getString("to")))
            else -> ToolOut("Unknown tool: $name", true)
        }
    }

    private val dateFmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)

    private fun sizeText(bytes: Long): String = when {
        bytes >= 1L shl 30 -> String.format(Locale.US, "%.1f GB", bytes / (1L shl 30).toDouble())
        bytes >= 1L shl 20 -> String.format(Locale.US, "%.1f MB", bytes / (1L shl 20).toDouble())
        bytes >= 1L shl 10 -> String.format(Locale.US, "%.1f KB", bytes / (1L shl 10).toDouble())
        else -> "$bytes B"
    }

    private fun listDirectory(dir: File): ToolOut {
        if (!dir.exists()) return ToolOut("Not found: ${dir.absolutePath}", true)
        if (!dir.isDirectory) return ToolOut("Not a folder: ${dir.absolutePath}", true)
        val entries = dir.listFiles() ?: return ToolOut("Can't open ${dir.absolutePath}", true)
        val sorted = entries.sortedWith(compareBy<File>({ !it.isDirectory }, { it.name.lowercase() }))
        val sb = StringBuilder("${dir.absolutePath} (${entries.size} items)\n")
        for (f in sorted.take(MAX_LIST)) {
            if (f.isDirectory) {
                sb.append("[folder] ${f.name}/  (${f.list()?.size ?: 0} items)\n")
            } else {
                sb.append("${f.name}  ${sizeText(f.length())}  ${dateFmt.format(Date(f.lastModified()))}\n")
            }
        }
        if (sorted.size > MAX_LIST) sb.append("… and ${sorted.size - MAX_LIST} more\n")
        return ToolOut(sb.toString())
    }

    private fun searchFiles(start: File, query: String): ToolOut {
        if (!start.isDirectory) return ToolOut("Not a folder: ${start.absolutePath}", true)
        val q = query.lowercase()
        val hits = mutableListOf<File>()
        val stack = ArrayDeque<File>().apply { add(start) }
        var scanned = 0
        while (stack.isNotEmpty() && hits.size < MAX_SEARCH && scanned < 200_000) {
            val dir = stack.removeLast()
            val children = dir.listFiles() ?: continue
            for (f in children) {
                scanned++
                if (f.name.startsWith(".")) continue
                if (f.name.lowercase().contains(q)) hits.add(f)
                if (f.isDirectory && f.absolutePath != File(root, "Android").absolutePath) stack.add(f)
                if (hits.size >= MAX_SEARCH) break
            }
        }
        if (hits.isEmpty()) return ToolOut("No files or folders matching \"$query\" under ${start.absolutePath}")
        val sb = StringBuilder("${hits.size} matches:\n")
        for (f in hits) {
            sb.append(f.absolutePath)
            if (f.isDirectory) sb.append("/") else sb.append("  ${sizeText(f.length())}  ${dateFmt.format(Date(f.lastModified()))}")
            sb.append("\n")
        }
        if (hits.size >= MAX_SEARCH) sb.append("(stopped at $MAX_SEARCH results; search a narrower folder)\n")
        return ToolOut(sb.toString())
    }

    private fun readTextFile(file: File): ToolOut {
        if (!file.isFile) return ToolOut("Not a file: ${file.absolutePath}", true)
        val bytes = file.inputStream().use { s ->
            val buf = ByteArray(MAX_READ_BYTES)
            val n = s.read(buf).coerceAtLeast(0)
            buf.copyOf(n)
        }
        val zeros = bytes.take(4000).count { it == 0.toByte() }
        if (zeros > 0) return ToolOut("${file.name} looks like a binary file, not text. Use view_image for pictures.", true)
        var text = String(bytes, Charsets.UTF_8)
        if (file.length() > MAX_READ_BYTES) text += "\n\n[truncated: showing the first ${sizeText(MAX_READ_BYTES.toLong())} of ${sizeText(file.length())}]"
        return ToolOut(text)
    }

    private fun viewImage(file: File): ToolOut {
        if (!file.isFile) return ToolOut("Not a file: ${file.absolutePath}", true)
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0) return ToolOut("Can't open ${file.name} as an image.", true)

        var sample = 1
        while (bounds.outWidth / (sample * 2) >= MAX_IMAGE_SIDE && bounds.outHeight / (sample * 2) >= MAX_IMAGE_SIDE) sample *= 2
        var bmp = BitmapFactory.decodeFile(file.absolutePath, BitmapFactory.Options().apply { inSampleSize = sample })
            ?: return ToolOut("Can't open ${file.name} as an image.", true)
        val longest = maxOf(bmp.width, bmp.height)
        if (longest > MAX_IMAGE_SIDE) {
            val scale = MAX_IMAGE_SIDE.toFloat() / longest
            val scaled = Bitmap.createScaledBitmap(bmp, (bmp.width * scale).toInt(), (bmp.height * scale).toInt(), true)
            if (scaled != bmp) bmp.recycle()
            bmp = scaled
        }
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.JPEG, 85, out)
        bmp.recycle()
        val data = Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)

        val blocks = JSONArray()
            .put(JSONObject().put("type", "image").put("source", JSONObject()
                .put("type", "base64").put("media_type", "image/jpeg").put("data", data)))
            .put(JSONObject().put("type", "text").put("text",
                "${file.absolutePath} (original ${bounds.outWidth}x${bounds.outHeight}, ${sizeText(file.length())}, " +
                    "modified ${dateFmt.format(Date(file.lastModified()))})"))
        return ToolOut(blocks)
    }

    private fun writeTextFile(file: File, content: String): ToolOut {
        val action = if (file.exists()) "Overwrite" else "Create"
        if (!confirm("$action file?", "${file.absolutePath}\n\n${content.take(400)}${if (content.length > 400) "…" else ""}"))
            return ToolOut("The user denied this write.", true)
        file.parentFile?.mkdirs()
        file.writeText(content)
        return ToolOut("Saved ${file.absolutePath} (${sizeText(file.length())})")
    }

    private fun createFolder(dir: File): ToolOut {
        if (dir.isDirectory) return ToolOut("Already exists: ${dir.absolutePath}")
        if (!confirm("Create folder?", dir.absolutePath)) return ToolOut("The user denied this.", true)
        return if (dir.mkdirs()) ToolOut("Created ${dir.absolutePath}") else ToolOut("Couldn't create ${dir.absolutePath}", true)
    }

    private fun moveFile(from: File, to: File): ToolOut {
        if (!from.exists()) return ToolOut("Not found: ${from.absolutePath}", true)
        val target = if (to.isDirectory) File(to, from.name) else to
        if (target.exists()) return ToolOut("Something already exists at ${target.absolutePath}", true)
        if (!confirm("Move?", "${from.absolutePath}\n→\n${target.absolutePath}")) return ToolOut("The user denied this move.", true)
        target.parentFile?.mkdirs()
        return if (from.renameTo(target)) ToolOut("Moved to ${target.absolutePath}")
        else ToolOut("Couldn't move ${from.absolutePath}", true)
    }

    private fun confirm(title: String, message: String): Boolean {
        val latch = CountDownLatch(1)
        val allowed = AtomicBoolean(false)
        runOnUiThread {
            AlertDialog.Builder(this)
                .setTitle(title)
                .setMessage(message)
                .setCancelable(false)
                .setPositiveButton("Allow") { _, _ -> allowed.set(true); latch.countDown() }
                .setNegativeButton("Deny") { _, _ -> latch.countDown() }
                .show()
        }
        latch.await()
        return allowed.get()
    }

    companion object {
        const val DEFAULT_MODEL = "claude-sonnet-5-5"
        const val MAX_STEPS = 25
        const val MAX_LIST = 400
        const val MAX_SEARCH = 200
        const val MAX_READ_BYTES = 200_000
        const val MAX_IMAGE_SIDE = 1280

        val COLOR_YOU = Color.parseColor("#1A73E8")
        val COLOR_CLAUDE = Color.parseColor("#D97757")
        val COLOR_NOTE = Color.parseColor("#777777")
        val COLOR_ERROR = Color.parseColor("#D93025")

        private fun str(desc: String) = JSONObject().put("type", "string").put("description", desc)

        private fun tool(name: String, desc: String, props: JSONObject, required: List<String>) =
            JSONObject()
                .put("name", name)
                .put("description", desc)
                .put("input_schema", JSONObject()
                    .put("type", "object")
                    .put("properties", props)
                    .put("required", JSONArray(required)))

        val TOOLS: JSONArray = JSONArray()
            .put(tool("list_directory",
                "List the files and folders in a folder on the phone, with sizes and dates. Use an empty path for the storage root.",
                JSONObject().put("path", str("Folder path, e.g. \"Download\" or \"DCIM/Camera\"")), listOf("path")))
            .put(tool("search_files",
                "Search a folder and all its subfolders for files or folders whose name contains the query (case-insensitive).",
                JSONObject()
                    .put("path", str("Folder to search in; empty for the whole storage"))
                    .put("query", str("Part of the file name, e.g. \"invoice\" or \".pdf\"")),
                listOf("path", "query")))
            .put(tool("read_text_file",
                "Read a text file (txt, md, csv, json, html, code, etc.). Large files are cut off at 200 KB.",
                JSONObject().put("path", str("File path")), listOf("path")))
            .put(tool("view_image",
                "Look at a photo or picture (jpg, png, webp, heic, gif). Returns the image so you can describe it.",
                JSONObject().put("path", str("Image file path")), listOf("path")))
            .put(tool("write_text_file",
                "Create or overwrite a text file. The user must approve it on screen.",
                JSONObject().put("path", str("File path")).put("content", str("Full text to write")),
                listOf("path", "content")))
            .put(tool("create_folder",
                "Create a new folder. The user must approve it on screen.",
                JSONObject().put("path", str("Folder path")), listOf("path")))
            .put(tool("move_file",
                "Move or rename a file or folder. If 'to' is an existing folder, the item goes inside it. The user must approve it on screen.",
                JSONObject().put("from", str("Current path")).put("to", str("New path or destination folder")),
                listOf("from", "to")))
    }
}
