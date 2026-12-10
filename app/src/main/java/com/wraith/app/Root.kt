package com.wraith.app

import android.content.Context
import android.os.Build
import java.io.File
import java.util.concurrent.TimeUnit

/** Runs commands as root through `su`. Wraith cannot do anything without it. */
object Root {
    /** Quotes one argument for `sh -c`. */
    fun q(s: String): String = "'" + s.replace("'", "'\\''") + "'"

    /** Runs [command] as root. Returns the exit code and the combined output. */
    fun run(command: String, timeoutSec: Long = 30): Pair<Int, String> {
        val p = ProcessBuilder("su", "-c", command).redirectErrorStream(true).start()
        if (!p.waitFor(timeoutSec, TimeUnit.SECONDS)) {
            p.destroy()
            return -1 to "timed out after ${timeoutSec}s"
        }
        return p.exitValue() to p.inputStream.bufferedReader().readText()
    }

    /**
     * True only if `su` is present and grants uid 0. The first call shows the root manager's
     * prompt, so the timeout is long enough for the user to answer it.
     */
    fun isRooted(): Boolean = try {
        val (code, out) = run("id -u", timeoutSec = 120)
        code == 0 && out.trim() == "0"
    } catch (e: Exception) {
        false
    }

    /** Copies the bundled ARP helper for this CPU into app storage and makes it executable. */
    fun installHelper(context: Context): File {
        val abi = Build.SUPPORTED_ABIS.firstOrNull { it == "arm64-v8a" || it == "x86_64" }
            ?: error("Unsupported CPU. Wraith needs arm64-v8a or x86_64.")
        val target = File(context.filesDir, "wraith-arp")
        val staging = File(context.filesDir, "wraith-arp.tmp")
        context.assets.open("helpers/wraith-arp-$abi").use { input ->
            staging.outputStream().use { input.copyTo(it) }
        }
        staging.setExecutable(true, false)
        // Rename instead of writing in place: writing over a binary that is still running
        // fails with ETXTBSY, while rename replaces it safely.
        check(staging.renameTo(target)) { "Could not replace ${target.name}" }
        return target
    }
}

/** Network details of the interface Wraith is attached to. */
data class Lan(
    val iface: String,
    val myIp: String,
    val myMac: String,
    val prefix: Int,
    val gwIp: String,
    val gwMac: String?,
)

object LanInfo {
    /**
     * Finds the interface, gateway, our address and the gateway MAC. Everything is read through
     * root: normal apps cannot read /proc/net/route on current Android, and the default route
     * is usually in a policy table that /proc/net/route does not show.
     */
    fun detect(): Lan {
        val (routeCode, routeOut) = Root.run("ip -4 route get 8.8.8.8")
        val route = Regex("""via (\S+) dev (\S+).*?src (\S+)""").find(routeOut)
        check(routeCode == 0 && route != null) {
            "No default route found. Connect to Wi-Fi first. (${routeOut.trim()})"
        }
        val (gwIp, iface, myIp) = route.destructured

        val (_, addrOut) = Root.run("ip -4 -o addr show dev ${Root.q(iface)}")
        val prefix = Regex("""inet ${Regex.escape(myIp)}/(\d+)""").find(addrOut)
            ?.groupValues?.get(1)?.toInt()
            ?: error("Could not read the subnet prefix for $iface")

        val (_, macOut) = Root.run("cat /sys/class/net/${Root.q(iface)}/address")
        val myMac = macOut.trim()

        return Lan(iface, myIp, myMac, prefix, gwIp, gwMacFromArpCache(gwIp))
    }

    /** Looks up the gateway MAC in the kernel ARP cache, if the gateway has answered recently. */
    fun gwMacFromArpCache(gwIp: String): String? {
        val (_, out) = Root.run("cat /proc/net/arp")
        return out.lines().drop(1)
            .map { it.trim().split(Regex("\\s+")) }
            .firstOrNull { it.size >= 4 && it[0] == gwIp && it[3] != "00:00:00:00:00:00" }
            ?.get(3)
    }
}

fun ipToLong(ip: String): Long =
    ip.split('.').fold(0L) { acc, part -> (acc shl 8) or part.toLong() }

fun longToIp(v: Long): String =
    "${(v shr 24) and 0xff}.${(v shr 16) and 0xff}.${(v shr 8) and 0xff}.${v and 0xff}"
