package dev.barrenbox

class BridgeError(val kind: String, message: String) : RuntimeException(message)
