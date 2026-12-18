package com.vordhosbn.shellcase.runtime

import java.io.File

/** An operation understood by host.sh. Each argument stays a single argv element, even for Bash. */
class GuestCommand(val operation: String, val argument: String = "", private vararg val extra: String) {
    fun arguments(home: File) = arrayOf(
        "-l", home.resolve("shellcase").path, "bash", home.resolve("host.sh").path,
        operation, argument, *extra
    )
}

/** A running terminal command. Only the runtime adapter needs to know Cortex's PTY API. */
interface GuestProcess {
    fun sendLine(text: String)
    fun stop()
    fun drain(onText: (String) -> Unit): Int
}
