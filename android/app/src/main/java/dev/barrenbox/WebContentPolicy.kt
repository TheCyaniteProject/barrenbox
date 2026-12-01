package dev.barrenbox

object WebContentPolicy {
    // The shell keeps its own scripts/styles local, but its app frame may navigate.
    const val SHELL = "default-src 'self'; frame-src https: http: blob: data:; script-src 'self'; style-src 'self'; img-src 'self' data:"
    // Imported apps keep inline code, while embedded websites use their own policies.
    const val IMPORTED_APP = "script-src 'self' 'unsafe-inline' 'unsafe-eval' blob:; style-src 'unsafe-inline'; frame-src https: http: blob: data:; object-src 'none'"
}
