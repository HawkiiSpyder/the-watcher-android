package com.hawkii.jevwatcher.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import android.system.OsConstants
import androidx.core.app.NotificationCompat
import com.hawkii.jevwatcher.guard.GuardBand
import com.hawkii.jevwatcher.guard.LiveObservationFeed
import com.hawkii.jevwatcher.guard.LockScope
import com.hawkii.jevwatcher.guard.NsfwGuardEngine
import com.hawkii.jevwatcher.guard.WatcherConfig
import com.hawkii.jevwatcher.storage.GuardLogStore
import com.hawkii.jevwatcher.ui.MainActivity
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.nio.ByteBuffer
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * Layer 0 — Production-Grade Zero-Root Local On-Device DNS Sinkhole (Android VpnService).
 *
 * - Routes ONLY DNS UDP/53 queries to virtual DNS IP (10.111.222.1/32); normal HTTPS/WebRTC/media
 *   traffic never enters the TUN interface.
 * - Uses a 12-thread concurrent pool so apps like Sesame AI & System Updates resolve dozens of
 *   simultaneous DNS lookups with zero head-of-line blocking.
 * - Computes valid IPv4 + UDP pseudo-header checksums so strict stacks never drop DNS replies.
 * - Blocked domains receive instant NXDOMAIN (<1ms); allowed queries forward to Cloudflare Family
 *   (1.1.1.3) with automatic fallback to 8.8.8.8 so normal apps never time out.
 */
class JevDnsVpnService : VpnService() {

    companion object {
        const val ACTION_START = "com.hawkii.jevwatcher.START_DNS_VPN"
        const val ACTION_STOP = "com.hawkii.jevwatcher.STOP_DNS_VPN"
        private const val CHANNEL_ID = "jev_dns_sinkhole"
        private const val NOTIF_ID = 8772
        private const val VIRTUAL_CLIENT_IP = "10.111.222.2"
        private const val VIRTUAL_DNS_IP = "10.111.222.1"
        private const val PRIMARY_UPSTREAM_DNS = "1.1.1.3"
        private const val FALLBACK_UPSTREAM_DNS = "8.8.8.8"

        private val BYPASS_SYSTEM_APPS = listOf(
            "com.android.phone",
            "com.android.dynsystem",
            "com.android.providers.downloads",
        )

        @Volatile
        var isRunning: Boolean = false
            private set

        @Volatile
        var isLockdownWarning: Boolean = false
            private set

        val totalQueries = AtomicInteger(0)
        val blockedQueries = AtomicInteger(0)

        fun extractDnsQueryDomain(dnsPayload: ByteArray, offset: Int = 0, length: Int = dnsPayload.size): String {
            if (length < 13) return ""
            val sb = StringBuilder()
            var pos = offset + 12
            val end = offset + length
            var safety = 0
            while (pos < end && safety++ < 64) {
                val labelLen = dnsPayload[pos].toInt() and 0xFF
                if (labelLen == 0) break
                if ((labelLen and 0xC0) != 0) break
                pos++
                if (pos + labelLen > end) break
                if (sb.isNotEmpty()) sb.append('.')
                for (i in 0 until labelLen) {
                    sb.append((dnsPayload[pos + i].toInt() and 0xFF).toChar())
                }
                pos += labelLen
            }
            return sb.toString().lowercase()
        }

        fun buildNxdomainResponse(query: ByteArray): ByteArray {
            val resp = query.copyOf()
            if (resp.size < 12) return resp
            val rd = resp[2].toInt() and 0x01
            resp[2] = (0x80 or rd).toByte()
            resp[3] = 0x83.toByte() // RA=1, RCODE=3 (NXDOMAIN)
            resp[6] = 0; resp[7] = 0
            resp[8] = 0; resp[9] = 0
            resp[10] = 0; resp[11] = 0
            return resp
        }

        /**
         * Build a minimal DNS A-record query packet for a domain (used by on-device self-test).
         */
        fun buildDnsQueryPacket(domain: String): ByteArray {
            val labels = domain.trim().lowercase().split(".").filter { it.isNotEmpty() }
            val out = java.io.ByteArrayOutputStream()
            // 12-byte DNS header: ID=0x4A56 ("JV"), standard query RD=1, QDCOUNT=1
            out.write(byteArrayOf(0x4A, 0x56, 0x01, 0x00, 0x00, 0x01, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00))
            for (lbl in labels) {
                val b = lbl.toByteArray(Charsets.US_ASCII)
                out.write(b.size and 0xFF)
                out.write(b)
            }
            out.write(0) // root terminator
            out.write(byteArrayOf(0x00, 0x01, 0x00, 0x01)) // QTYPE=A, QCLASS=IN
            return out.toByteArray()
        }

        /**
         * Core DNS filter decision used by both the live TUN loop and the on-device self-test.
         * Returns Pair(wasBlocked, nxdomainResponseOrNull) and increments live counters.
         */
        fun evaluateDnsQuery(
            dnsQuery: ByteArray,
            customDomains: Set<String>,
            store: GuardLogStore? = null,
            activeApp: String = "network",
        ): Pair<Boolean, ByteArray?> {
            val domain = extractDnsQueryDomain(dnsQuery)
            totalQueries.incrementAndGet()
            store?.incrementCounter(GuardLogStore.KEY_LIFETIME_DNS_QUERIES, 1L)
            val blocked = domain.isNotBlank() && NsfwGuardEngine.isDomainBlocked(domain, customDomains)
            if (blocked) {
                blockedQueries.incrementAndGet()
                store?.incrementCounter(GuardLogStore.KEY_LIFETIME_DNS_BLOCKED, 1L)
                store?.recordDnsBlockGrouped(domain, activeApp)
                LiveObservationFeed.record(
                    source = "L0-DNS",
                    band = GuardBand.RED,
                    packageName = activeApp,
                    summary = "DNS Blocked: $domain -> NXDOMAIN",
                    verdict = "[Layer 0 DNS] dns_sinkhole_block (Blocked before network load)",
                    force = true,
                )
                return true to buildNxdomainResponse(dnsQuery)
            }
            return false to null
        }
    }

    private var vpnInterface: ParcelFileDescriptor? = null
    private var readerThread: Thread? = null
    private var dnsPool: ExecutorService? = null
    private val outputLock = Any()

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            if (WatcherConfig.isLocked(applicationContext, LockScope.DNS_SINKHOLE)) {
                return START_STICKY
            }
            WatcherConfig.setDnsAutoStartEnabled(applicationContext, false)
            stopVpn()
            stopSelf()
            return START_NOT_STICKY
        }

        WatcherConfig.setDnsAutoStartEnabled(applicationContext, true)
        val notif = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIF_ID, notif)
        }
        startVpn()
        return START_STICKY
    }

    private fun startVpn() {
        if (isRunning) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            isLockdownWarning = isLockdownEnabled
        }
        try {
            val builder = Builder()
                .setSession("The Watcher Local DNS Guard")
                .addAddress(VIRTUAL_CLIENT_IP, 32)
                .addDnsServer(VIRTUAL_DNS_IP)
                .addRoute(VIRTUAL_DNS_IP, 32)
                .allowFamily(OsConstants.AF_INET)
                .allowFamily(OsConstants.AF_INET6)
                .allowBypass()
                .setBlocking(true)
                .setMtu(1500)

            // Never loop JEV Watcher itself or stall core system update/telephony packages
            try { builder.addDisallowedApplication(packageName) } catch (_: Exception) {}
            for (pkg in BYPASS_SYSTEM_APPS) {
                try { builder.addDisallowedApplication(pkg) } catch (_: Exception) {}
            }

            vpnInterface = builder.establish() ?: run {
                stopSelf()
                return
            }
            isRunning = true
            dnsPool = Executors.newFixedThreadPool(12)

            readerThread = Thread({ runPacketLoop() }, "JevDnsTunReader").apply {
                isDaemon = true
                start()
            }
        } catch (_: Exception) {
            stopVpn()
            stopSelf()
        }
    }

    private fun runPacketLoop() {
        val pfd = vpnInterface ?: return
        val input = FileInputStream(pfd.fileDescriptor)
        val output = FileOutputStream(pfd.fileDescriptor)
        val packetBuf = ByteArray(4096)
        val primaryAddr = InetAddress.getByName(PRIMARY_UPSTREAM_DNS)
        val fallbackAddr = InetAddress.getByName(FALLBACK_UPSTREAM_DNS)

        while (isRunning && !Thread.currentThread().isInterrupted) {
            val len = try {
                input.read(packetBuf)
            } catch (_: Exception) {
                break
            }
            if (len <= 28) continue

            val version = (packetBuf[0].toInt() shr 4) and 0xF
            if (version != 4) continue
            val ihl = (packetBuf[0].toInt() and 0xF) * 4
            val protocol = packetBuf[9].toInt() and 0xFF
            if (protocol != 17 || len < ihl + 8) continue

            val dstPort = ((packetBuf[ihl + 2].toInt() and 0xFF) shl 8) or (packetBuf[ihl + 3].toInt() and 0xFF)
            if (dstPort != 53) continue

            val srcPort = ((packetBuf[ihl].toInt() and 0xFF) shl 8) or (packetBuf[ihl + 1].toInt() and 0xFF)
            val udpPayloadOffset = ihl + 8
            if (len - udpPayloadOffset < 12) continue

            val srcIp = packetBuf.copyOfRange(12, 16)
            val dstIp = packetBuf.copyOfRange(16, 20)
            val dnsQuery = packetBuf.copyOfRange(udpPayloadOffset, len)

            dnsPool?.execute {
                handleDnsQuery(dnsQuery, srcIp, dstIp, srcPort, primaryAddr, fallbackAddr, output)
            }
        }
    }

    private fun handleDnsQuery(
        dnsQuery: ByteArray,
        srcIp: ByteArray,
        dstIp: ByteArray,
        srcPort: Int,
        primaryAddr: InetAddress,
        fallbackAddr: InetAddress,
        output: FileOutputStream,
    ) {
        val customDomains = WatcherConfig.getCustomDomains(applicationContext)
        val store = GuardLogStore.getInstance(applicationContext)
        val activeApp = JevAccessibilityService.lastScannedPackage.ifBlank { "network" }
        val (blocked, nxResp) = evaluateDnsQuery(dnsQuery, customDomains, store, activeApp)

        val dnsResponse: ByteArray? = if (blocked) {
            nxResp
        } else {
            forwardToUpstream(dnsQuery, primaryAddr, 1200)
                ?: forwardToUpstream(dnsQuery, fallbackAddr, 1200)
        }

        if (dnsResponse != null && isRunning) {
            val replyPacket = buildIpv4UdpPacket(
                srcIp = dstIp,
                dstIp = srcIp,
                srcPort = 53,
                dstPort = srcPort,
                payload = dnsResponse,
            )
            synchronized(outputLock) {
                try {
                    output.write(replyPacket)
                } catch (_: Exception) {
                }
            }
        }
    }

    private fun forwardToUpstream(query: ByteArray, upstream: InetAddress, timeoutMs: Int): ByteArray? {
        return try {
            DatagramSocket().use { sock ->
                protect(sock)
                sock.soTimeout = timeoutMs
                sock.send(DatagramPacket(query, query.size, upstream, 53))
                val respBuf = ByteArray(4096)
                val respPkt = DatagramPacket(respBuf, respBuf.size)
                sock.receive(respPkt)
                respBuf.copyOfRange(0, respPkt.length)
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun buildIpv4UdpPacket(
        srcIp: ByteArray,
        dstIp: ByteArray,
        srcPort: Int,
        dstPort: Int,
        payload: ByteArray,
    ): ByteArray {
        val udpLen = 8 + payload.size
        val totalLen = 20 + udpLen
        val buf = ByteBuffer.allocate(totalLen)
        // IPv4 Header (20 bytes)
        buf.put(0x45.toByte())
        buf.put(0x00.toByte())
        buf.putShort(totalLen.toShort())
        buf.putShort(0)
        buf.putShort(0x4000.toShort())
        buf.put(64.toByte())
        buf.put(17.toByte())
        buf.putShort(0)
        buf.put(srcIp)
        buf.put(dstIp)

        // UDP Header (8 bytes)
        buf.putShort(srcPort.toShort())
        buf.putShort(dstPort.toShort())
        buf.putShort(udpLen.toShort())
        buf.putShort(0)
        buf.put(payload)

        val arr = buf.array()
        // 1. IPv4 header checksum
        var ipSum = 0
        for (i in 0 until 20 step 2) {
            ipSum += ((arr[i].toInt() and 0xFF) shl 8) or (arr[i + 1].toInt() and 0xFF)
        }
        while ((ipSum ushr 16) != 0) ipSum = (ipSum and 0xFFFF) + (ipSum ushr 16)
        val ipCsum = ipSum.inv() and 0xFFFF
        arr[10] = (ipCsum ushr 8).toByte()
        arr[11] = (ipCsum and 0xFFFF).toByte()

        // 2. UDP pseudo-header + payload checksum (required by strict WebRTC / OS stacks)
        var udpSum = 0
        udpSum += ((srcIp[0].toInt() and 0xFF) shl 8) or (srcIp[1].toInt() and 0xFF)
        udpSum += ((srcIp[2].toInt() and 0xFF) shl 8) or (srcIp[3].toInt() and 0xFF)
        udpSum += ((dstIp[0].toInt() and 0xFF) shl 8) or (dstIp[1].toInt() and 0xFF)
        udpSum += ((dstIp[2].toInt() and 0xFF) shl 8) or (dstIp[3].toInt() and 0xFF)
        udpSum += 17 // UDP protocol
        udpSum += udpLen

        var idx = 20
        while (idx + 1 < totalLen) {
            udpSum += ((arr[idx].toInt() and 0xFF) shl 8) or (arr[idx + 1].toInt() and 0xFF)
            idx += 2
        }
        if (idx < totalLen) {
            udpSum += (arr[idx].toInt() and 0xFF) shl 8
        }
        while ((udpSum ushr 16) != 0) udpSum = (udpSum and 0xFFFF) + (udpSum ushr 16)
        var udpCsum = udpSum.inv() and 0xFFFF
        if (udpCsum == 0) udpCsum = 0xFFFF
        arr[26] = (udpCsum ushr 8).toByte()
        arr[27] = (udpCsum and 0xFF).toByte()

        return arr
    }

    private fun buildNotification(): Notification {
        val mgr = getSystemService(NotificationManager::class.java)
        mgr.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "JEV Local DNS Sinkhole", NotificationManager.IMPORTANCE_LOW)
        )
        val pi = PendingIntent.getActivity(
            this,
            8772,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_lock_lock)
            .setContentTitle("The Watcher Local DNS Sinkhole Active")
            .setContentText("Concurrent DNS guard active (1.1.1.3 + fallback)")
            .setOngoing(true)
            .setContentIntent(pi)
            .build()
    }

    private fun stopVpn() {
        isRunning = false
        try { readerThread?.interrupt() } catch (_: Exception) {}
        try { dnsPool?.shutdownNow() } catch (_: Exception) {}
        dnsPool = null
        try { vpnInterface?.close() } catch (_: Exception) {}
        vpnInterface = null
    }

    override fun onDestroy() {
        stopVpn()
        super.onDestroy()
    }
}
