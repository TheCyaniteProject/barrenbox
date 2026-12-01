package dev.barrenbox

object LibraryOrder {
    fun indices(current: List<String>, requested: List<String>): List<Int> {
        require(requested.size == current.size && requested.toSet().size == requested.size && requested.toSet() == current.toSet()) { "App list changed; reopen the tray and try again" }
        val positions = current.withIndex().associate { it.value to it.index }
        return requested.map { positions.getValue(it) }
    }
}
