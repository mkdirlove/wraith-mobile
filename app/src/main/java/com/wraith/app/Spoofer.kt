package com.wraith.app

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File

/**
 * Runs the ARP helper in spoof mode as root. The helper restores the targets' ARP
 * tables when it receives SIGTERM, so Stop sends that signal and waits for the exit.
 */
class Spoofer(
    private val helper: File,
    private val lan: Lan,
    private val scope: CoroutineScope,
    private val onLog: (String) -> Unit,
    private val onExit: (Int) -> Unit,
) {
    private var proc: Process? = null
    private val pidFile = File(helper.parentFile, "spoof.pid").absolutePath

    /** [targets] are IPv4 addresses. [targetMacs] is parallel to it. */
    fun start(targets: List<Pair<String, String>>, gwMac: String, ppm: Int) {
        val args = listOf(helper.absolutePath, "spoof", lan.iface, lan.myMac, lan.gwIp, gwMac, ppm.toString()) +
            targets.map { "${it.first}=${it.second}" }
        // `exec` keeps the shell's PID, which is written to pidFile, so Stop can signal the helper.
        val cmd = "echo \$\$ > ${Root.q(pidFile)}; exec " + args.joinToString(" ") { Root.q(it) }

        val p = ProcessBuilder("su", "-c", cmd).redirectErrorStream(true).start()
        proc = p
        Thread {
            p.inputStream.bufferedReader().useLines { lines ->
                lines.forEach { line -> scope.launch(Dispatchers.Main) { onLog(line) } }
            }
            val code = p.waitFor()
            scope.launch(Dispatchers.Main) { onExit(code) }
        }.start()
    }

    /** Asks the helper to restore the targets and exit. Kills it if it does not exit in time. */
    fun stop() {
        val p = proc ?: return
        Thread { Root.run("kill -TERM \$(cat ${Root.q(pidFile)}) 2>/dev/null") }.start()
        scope.launch(Dispatchers.IO) {
            delay(20_000)
            if (p.isAlive) p.destroy()
        }
    }
}
