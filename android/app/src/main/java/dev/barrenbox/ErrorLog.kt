package dev.barrenbox

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

class ErrorLog(private val root: File) {
    private fun file(id: String) = File(File(root, id), "errors.json")
    @Synchronized fun list(id: String): JSONArray = file(id).takeIf { it.exists() }?.let { JSONArray(it.readText()) } ?: JSONArray()
    @Synchronized fun report(id: String, args: JSONObject): JSONObject {
        val entry = JSONObject().put("id", UUID.randomUUID().toString()).put("timestamp", System.currentTimeMillis())
            .put("name", args.optString("name", "Error").take(120)).put("message", args.optString("message", "Unknown error").take(4096))
            .put("stack", args.optString("stack", "").take(8192)).put("source", args.optString("source", "app").take(1024))
        val previous = list(id); val result = JSONArray()
        for (i in maxOf(0, previous.length() - 199) until previous.length()) result.put(previous.get(i))
        result.put(entry)
        val temp = File(File(root, id), "errors.tmp"); temp.writeText(result.toString()); check(temp.renameTo(file(id))) { "Could not save error log" }
        return entry
    }
    @Synchronized fun clear(id: String) { file(id).delete() }
}
