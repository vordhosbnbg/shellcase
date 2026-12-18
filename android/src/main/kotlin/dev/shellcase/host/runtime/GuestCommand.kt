package dev.shellcase.host.runtime

import java.io.File

/** An operation understood by host.sh. The argument stays a single argv element, even for Bash. */
class GuestCommand(val operation: String, val argument: String = "") {
    fun arguments(home: File) = arrayOf(
        "-l", home.resolve("shellcase").path, "bash", home.resolve("host.sh").path,
        operation, argument
    )
}

/** A running terminal command. Only the runtime adapter needs to know Cortex's PTY API. */
interface GuestProcess {
    fun sendLine(text: String)
    fun stop()
    fun drain(onText: (String) -> Unit): Int
}
