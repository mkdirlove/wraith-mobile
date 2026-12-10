package com.wraith.app

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket

data class OpenPort(val port: Int, val service: String)

/** ARP discovery of the local subnet, run as root through the helper. */
object LanScan {
    suspend fun arpScan(helper: File, lan: Lan): List<Pair<String, String>> = withContext(Dispatchers.IO) {
        require(lan.prefix >= 24) { "Subnet /${lan.prefix} is too large. Wraith scans /24 or smaller." }
        val mask = (0xFFFFFFFFL shl (32 - lan.prefix)) and 0xFFFFFFFFL
        val network = ipToLong(lan.myIp) and mask
        val hosts = (1L shl (32 - lan.prefix)) - 2
        val count = minOf(hosts, 254L)
        val first = longToIp(network + 1)

        val (code, out) = Root.run(
            listOf(helper.absolutePath, "scan", lan.iface, lan.myIp, lan.myMac, first, count.toString())
                .joinToString(" ") { Root.q(it) },
            timeoutSec = 60,
        )
        check(code == 0) { "ARP scan failed: ${out.trim()}" }

        out.lines().mapNotNull { line ->
            val parts = line.trim().split(' ')
            if (parts.size == 2) parts[0] to parts[1] else null
        }
    }
}

/** TCP connect scan of common ports. Needs no root. */
object PortScan {
    private val services = mapOf(
        21 to "ftp", 22 to "ssh", 23 to "telnet", 25 to "smtp", 53 to "dns",
        80 to "http", 110 to "pop3", 111 to "rpcbind", 135 to "msrpc", 139 to "netbios",
        143 to "imap", 443 to "https", 445 to "smb", 465 to "smtps", 548 to "afp",
        554 to "rtsp", 587 to "submission", 631 to "ipp", 993 to "imaps", 995 to "pop3s",
        1025 to "msrpc", 1433 to "mssql", 1521 to "oracle", 1723 to "pptp", 1883 to "mqtt",
        2049 to "nfs", 2375 to "docker", 3000 to "http-dev", 3306 to "mysql", 3389 to "rdp",
        4443 to "https-alt", 5000 to "upnp", 5060 to "sip", 5432 to "postgres", 5555 to "adb",
        5601 to "kibana", 5672 to "amqp", 5900 to "vnc", 6379 to "redis", 7070 to "http-alt",
        8000 to "http-alt", 8008 to "http-alt", 8080 to "http-proxy", 8081 to "http-alt",
        8443 to "https-alt", 8888 to "http-alt", 9000 to "http-alt", 9100 to "jetdirect",
        9200 to "elasticsearch", 27017 to "mongodb",
    )

    /** The ports this scan checks, in order. A curated list of common services, not all 65535. */
    val PORTS: List<Int> = services.keys.sorted()

    suspend fun scan(ip: String): List<OpenPort> = coroutineScope {
        val limit = Semaphore(64)
        PORTS.map { port ->
            async(Dispatchers.IO) {
                limit.withPermit {
                    if (isOpen(ip, port)) OpenPort(port, services[port] ?: "unknown") else null
                }
            }
        }.awaitAll().filterNotNull()
    }

    private fun isOpen(ip: String, port: Int): Boolean = try {
        Socket().use { it.connect(InetSocketAddress(ip, port), 800) }
        true
    } catch (e: IOException) {
        false
    }
}
