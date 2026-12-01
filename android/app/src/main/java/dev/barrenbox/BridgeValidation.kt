package dev.barrenbox

object BridgeValidation {
    fun documentName(name: String) {
        if (name.isBlank() || name.length > 180 || name in setOf(".", "..") || name.any { it == '/' || it == '\\' || it.code < 32 }) throw BridgeError("TypeError", "Use a plain file or folder name (maximum 180 characters)")
    }
    fun documentAccess(flags: Int, write: Boolean) {
        // SAF grants use bit 1 for reading and bit 2 for writing. Check the app's
        // own grant, even if Android holds a broader grant for another HTML app.
        val required = if (write) 2 else 1
        if (flags and required == 0) throw BridgeError("NotAllowedError", if (write) "This document was opened read-only" else "Read access was not granted")
    }
    fun sensorPeriod(rate: Double): Int {
        if (!rate.isFinite() || rate < 1 || rate > 200) throw BridgeError("RangeError", "rateHz must be between 1 and 200")
        return (1000000 / rate).toInt()
    }
}
