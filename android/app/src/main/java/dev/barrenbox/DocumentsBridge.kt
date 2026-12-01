package dev.barrenbox

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract as DC
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.UUID
import java.util.concurrent.Executors

class DocumentsBridge(private val activity: Activity, private val root: File) {
    companion object { const val PICKER = 41; const val MAX_BYTES = 8 * 1024 * 1024 }
    private val resolver = activity.contentResolver
    private val io = Executors.newSingleThreadExecutor()
    private data class Pick(val app: String, val folder: Boolean, val writable: Boolean, val valid: () -> Boolean, val done: (Any?, Throwable?) -> Unit)
    private var pick: Pick? = null
    private fun file(app: String) = File(File(root, app), "documents.json")
    private fun records(app: String) = file(app).takeIf { it.exists() }?.let { JSONObject(it.readText()) } ?: JSONObject()
    private fun save(app: String, data: JSONObject) {
        val temp = File(File(root, app), "documents.tmp"); temp.writeText(data.toString()); check(temp.renameTo(file(app))) { "Could not save document access" }
    }
    private fun owned(app: String, id: String): JSONObject = records(app).optJSONObject(id) ?: throw BridgeError("NotAllowedError", "This app does not have that file or folder handle")
    private fun uri(record: JSONObject) = Uri.parse(record.getString("uri"))
    private fun requireWrite(record: JSONObject) { BridgeValidation.documentAccess(record.getInt("flags"), true) }
    private fun requireRead(record: JSONObject) { BridgeValidation.documentAccess(record.getInt("flags"), false) }
    private fun describe(record: JSONObject): JSONObject {
        var name = "Document"; var mime = "application/octet-stream"; var size: Any = JSONObject.NULL
        resolver.query(uri(record), arrayOf(DC.Document.COLUMN_DISPLAY_NAME, DC.Document.COLUMN_MIME_TYPE, DC.Document.COLUMN_SIZE), null, null, null)?.use {
            if (it.moveToFirst()) { name = it.getString(0) ?: name; mime = it.getString(1) ?: mime; if (!it.isNull(2)) size = it.getLong(2) }
        }
        return JSONObject().put("id", record.getString("id")).put("name", name).put("kind", if (mime == DC.Document.MIME_TYPE_DIR) "directory" else "file")
            .put("mimeType", mime).put("size", size).put("readable", record.getInt("flags") and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
            .put("writable", record.getInt("flags") and Intent.FLAG_GRANT_WRITE_URI_PERMISSION != 0).put("persistent", record.optBoolean("persistent"))
    }
    fun call(app: String, method: String, args: JSONObject, valid: () -> Boolean, done: (Any?, Throwable?) -> Unit) {
        if (method in setOf("documentsOpen", "documentsSave", "documentsFolder")) {
            if (pick != null) { done(null, BridgeError("InvalidStateError", "A document picker is already open")); return }
            val folder = method == "documentsFolder"
            val action = when (method) { "documentsOpen" -> Intent.ACTION_OPEN_DOCUMENT; "documentsSave" -> Intent.ACTION_CREATE_DOCUMENT; else -> Intent.ACTION_OPEN_DOCUMENT_TREE }
            val intent = Intent(action).apply {
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
                if (folder || method == "documentsSave" || args.optBoolean("writable", false)) addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                if (!folder) { addCategory(Intent.CATEGORY_OPENABLE); type = args.optString("mimeType", if (method == "documentsSave") "text/plain" else "*/*"); if (method == "documentsSave") putExtra(Intent.EXTRA_TITLE, args.optString("name", "document.txt")) }
            }
            pick = Pick(app, folder, folder || method == "documentsSave" || args.optBoolean("writable", false), valid, done)
            try { activity.startActivityForResult(intent, PICKER) } catch (error: Exception) { pick = null; done(null, error) }
            return
        }
        io.execute {
            try {
                if (!valid()) throw BridgeError("AbortError", "The app is no longer open")
                val result = synchronized(this) { operation(app, method, args) }
                activity.runOnUiThread { if (valid()) done(result, null) else done(null, BridgeError("AbortError", "The app is no longer open")) }
            } catch (error: Exception) { activity.runOnUiThread { done(null, error) } }
        }
    }
    fun onResult(result: Int, intent: Intent?) {
        val request = pick ?: return; pick = null
        if (!request.valid()) { request.done(null, BridgeError("AbortError", "The app is no longer open")); return }
        if (result != Activity.RESULT_OK || intent?.data == null) { request.done(null, null); return }
        io.execute {
            try {
                val value = synchronized(this) {
                    if (!request.valid()) throw BridgeError("AbortError", "The app is no longer open")
                    val selected = intent.data!!
                    val flags = intent.flags and (Intent.FLAG_GRANT_READ_URI_PERMISSION or (if (request.writable) Intent.FLAG_GRANT_WRITE_URI_PERMISSION else 0))
                    if (flags == 0) throw BridgeError("NotAllowedError", "The document provider did not grant access")
                    var persistent = false
                    try {
                        when (flags) {
                            Intent.FLAG_GRANT_READ_URI_PERMISSION -> resolver.takePersistableUriPermission(selected, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            Intent.FLAG_GRANT_WRITE_URI_PERMISSION -> resolver.takePersistableUriPermission(selected, Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                            else -> resolver.takePersistableUriPermission(selected, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                        }
                        persistent = true
                    } catch (_: SecurityException) { }
                    val id = UUID.randomUUID().toString()
                    val document = if (request.folder) DC.buildDocumentUriUsingTree(selected, DC.getTreeDocumentId(selected)) else selected
                    val record = JSONObject().put("id", id).put("root", id).put("uri", document.toString()).put("grantUri", selected.toString())
                        .put("flags", flags).put("persistent", persistent).put("folder", request.folder)
                    val all = records(request.app); all.put(id, record); save(request.app, all); describe(record)
                }
                activity.runOnUiThread { request.done(value, null) }
            } catch (error: Exception) { activity.runOnUiThread { request.done(null, error) } }
        }
    }
    private fun child(app: String, parent: JSONObject, document: Uri): JSONObject {
        val all = records(app)
        val existing = all.keys().asSequence().map { all.getJSONObject(it) }.firstOrNull { it.getString("uri") == document.toString() && it.getString("root") == parent.getString("root") }
        if (existing != null) return existing
        val id = UUID.randomUUID().toString()
        val record = JSONObject(parent.toString()).put("id", id).put("uri", document.toString()).put("folder", false)
        all.put(id, record); save(app, all); return record
    }
    private fun operation(app: String, method: String, args: JSONObject): Any? {
        if (method == "documentsGrants") {
            val all = records(app); val list = JSONArray()
            all.keys().forEach { id -> val record = all.getJSONObject(id); if (id == record.getString("root")) {
                try { list.put(describe(record)) } catch (_: Exception) { list.put(JSONObject().put("id", id).put("name", "Unavailable document").put("kind", if (record.optBoolean("folder")) "directory" else "file").put("available", false)) }
            } }; return list
        }
        val record = owned(app, args.getString("handle")); val document = uri(record)
        when (method) {
            "documentsRead" -> {
                requireRead(record)
                val bytes = resolver.openInputStream(document)?.use { input ->
                    val output = ByteArrayOutputStream(); val buffer = ByteArray(8192)
                    while (true) { val count = input.read(buffer); if (count < 0) break; if (output.size() + count > MAX_BYTES) throw BridgeError("QuotaExceededError", "Read is limited to 8 MiB per call"); output.write(buffer, 0, count) }; output.toByteArray()
                } ?: throw BridgeError("NotReadableError", "Could not open this document")
                return if (args.optString("encoding", "utf8") == "base64") Base64.getEncoder().encodeToString(bytes) else String(bytes, Charsets.UTF_8)
            }
            "documentsWrite" -> {
                requireWrite(record)
                val text = args.getString("data")
                if (text.length > MAX_BYTES * 4 / 3 + 8) throw BridgeError("QuotaExceededError", "Write is limited to 8 MiB per call")
                val bytes = if (args.optString("encoding", "utf8") == "base64") try { Base64.getDecoder().decode(text) } catch (_: IllegalArgumentException) { throw BridgeError("DataError", "Invalid base64 data") } else text.toByteArray(Charsets.UTF_8)
                if (bytes.size > MAX_BYTES) throw BridgeError("QuotaExceededError", "Write is limited to 8 MiB per call")
                resolver.openOutputStream(document, "wt")?.use { it.write(bytes) } ?: throw BridgeError("NotWritableError", "Could not write this document")
                return true
            }
            "documentsList" -> {
                requireRead(record)
                if (describe(record).getString("kind") != "directory") throw BridgeError("TypeMismatchError", "Expected a folder handle")
                val tree = Uri.parse(record.getString("grantUri")); val children = DC.buildChildDocumentsUriUsingTree(tree, DC.getDocumentId(document)); val list = JSONArray()
                resolver.query(children, arrayOf(DC.Document.COLUMN_DOCUMENT_ID), null, null, null)?.use { cursor ->
                    while (cursor.moveToNext()) list.put(describe(child(app, record, DC.buildDocumentUriUsingTree(tree, cursor.getString(0)))))
                }; return list
            }
            "documentsCreateFile", "documentsCreateDirectory" -> {
                requireWrite(record)
                if (describe(record).getString("kind") != "directory") throw BridgeError("TypeMismatchError", "Expected a folder handle")
                val name = args.getString("name")
                BridgeValidation.documentName(name)
                val mime = if (method == "documentsCreateDirectory") DC.Document.MIME_TYPE_DIR else args.optString("mimeType", "text/plain")
                val created = DC.createDocument(resolver, document, mime, name) ?: throw BridgeError("NotSupportedError", "The provider could not create this document")
                return describe(child(app, record, created))
            }
            "documentsRemove" -> { requireWrite(record); if (!DC.deleteDocument(resolver, document)) throw BridgeError("NotSupportedError", "The provider could not delete this document"); forget(app, record); return true }
            "documentsRevoke" -> { forget(app, record); return true }
            else -> throw BridgeError("NotSupportedError", "Unknown document operation")
        }
    }
    private fun forget(app: String, record: JSONObject) {
        val all = records(app); val id = record.getString("id"); val grant = record.getString("grantUri")
        val remove = all.keys().asSequence().filter { it == id || (id == record.getString("root") && all.getJSONObject(it).getString("root") == id) }.toList()
        remove.forEach { all.remove(it) }; save(app, all); releaseIfUnused(grant)
    }
    private fun releaseIfUnused(grant: String) {
        val used = root.listFiles()?.filter { it.isDirectory }?.any { directory ->
            val all = records(directory.name); all.keys().asSequence().any { all.getJSONObject(it).getString("grantUri") == grant }
        } ?: false
        if (!used) resolver.persistedUriPermissions.firstOrNull { it.uri.toString() == grant }?.let {
            val flags = (if (it.isReadPermission) Intent.FLAG_GRANT_READ_URI_PERMISSION else 0) or (if (it.isWritePermission) Intent.FLAG_GRANT_WRITE_URI_PERMISSION else 0)
            try { resolver.releasePersistableUriPermission(it.uri, flags) } catch (_: SecurityException) { }
        }
    }
    @Synchronized fun revokeAll(app: String) {
        val all = records(app); val grants = all.keys().asSequence().map { all.getJSONObject(it).getString("grantUri") }.toSet()
        file(app).delete(); grants.forEach { releaseIfUnused(it) }
    }
    fun close() { pick = null; io.shutdownNow() }
}
