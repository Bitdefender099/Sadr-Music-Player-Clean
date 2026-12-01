package com.sadr.musicplayer

import android.content.Context
import android.net.wifi.WifiManager
import android.util.Xml
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.xmlpull.v1.XmlPullParser
import java.io.ByteArrayInputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URL
import java.nio.charset.StandardCharsets

data class DlnaProtocolInfo(
    val protocol: String,
    val network: String,
    val contentFormat: String,
    val additionalInfo: String
)

data class DlnaRenderer(
    val friendlyName: String,
    val location: String,
    val controlUrl: String?,
    val sinkProtocols: List<DlnaProtocolInfo>
)

object DlnaDiscovery {
    private val searchTargets = listOf(
        "ssdp:all",
        "upnp:rootdevice",
        "urn:schemas-upnp-org:device:MediaRenderer:1"
    )

    suspend fun discover(context: Context): List<DlnaRenderer> = withContext(Dispatchers.IO) {
        val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        val lock = wifi.createMulticastLock("SadrPlayer-DLNA").apply {
            setReferenceCounted(false)
            acquire()
        }
        try {
            val locations = linkedSetOf<String>()
            DatagramSocket().use { socket ->
                socket.soTimeout = 350
                socket.broadcast = true
                val destination = InetAddress.getByName("239.255.255.250")
                repeat(2) {
                    for (target in searchTargets) {
                        val message = ("M-SEARCH * HTTP/1.1\r\n" +
                            "HOST: 239.255.255.250:1900\r\n" +
                            "MAN: \"ssdp:discover\"\r\n" +
                            "MX: 2\r\nST: $target\r\n\r\n")
                            .toByteArray(StandardCharsets.US_ASCII)
                        socket.send(DatagramPacket(message, message.size, destination, 1900))
                    }
                    val deadline = System.currentTimeMillis() + 2300
                    while (System.currentTimeMillis() < deadline) {
                        val buffer = ByteArray(8192)
                        val packet = DatagramPacket(buffer, buffer.size)
                        try {
                            socket.receive(packet)
                            val response = String(packet.data, 0, packet.length, StandardCharsets.US_ASCII)
                            response.lineSequence().firstOrNull {
                                it.startsWith("LOCATION:", ignoreCase = true)
                            }?.substringAfter(":")?.trim()?.takeIf {
                                it.startsWith("http://") || it.startsWith("https://")
                            }?.let(locations::add)
                        } catch (_: java.net.SocketTimeoutException) {
                            // Continue until this discovery window closes.
                        }
                    }
                }
            }
            locations.mapNotNull { location ->
                runCatching { readRenderer(location) }.getOrNull()
            }.distinctBy { it.location }
        } finally {
            if (lock.isHeld) lock.release()
        }
    }

    private fun readRenderer(location: String): DlnaRenderer {
        val description = httpGet(location)
        var friendlyName = URL(location).host
        var connectionManagerType: String? = null
        var connectionManagerControl: String? = null
        var baseUrl: String? = null

        val parser = Xml.newPullParser()
        parser.setInput(ByteArrayInputStream(description.toByteArray(Charsets.UTF_8)), "UTF-8")
        var event = parser.eventType
        var currentTag = ""
        var serviceType: String? = null
        var controlUrl: String? = null
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> currentTag = parser.name
                XmlPullParser.TEXT -> {
                    val value = parser.text.trim()
                    when (currentTag) {
                        "friendlyName" -> if (value.isNotEmpty()) friendlyName = value
                        "URLBase" -> if (value.isNotEmpty()) baseUrl = value
                        "serviceType" -> serviceType = value
                        "controlURL" -> controlUrl = value
                    }
                }
                XmlPullParser.END_TAG -> {
                    if (parser.name == "service") {
                        if (serviceType?.contains("ConnectionManager", true) == true && controlUrl != null) {
                            connectionManagerType = serviceType
                            connectionManagerControl = controlUrl
                        }
                        serviceType = null
                        controlUrl = null
                    }
                    currentTag = ""
                }
            }
            event = parser.next()
        }

        val sink = if (connectionManagerType != null && connectionManagerControl != null) {
            val endpoint = resolveUrl(baseUrl ?: location, connectionManagerControl!!)
            getProtocolInfo(endpoint, connectionManagerType!!)
        } else emptyList()

        return DlnaRenderer(friendlyName, location, connectionManagerControl, sink)
    }

    private fun getProtocolInfo(controlUrl: String, serviceType: String): List<DlnaProtocolInfo> {
        val body = """<?xml version="1.0" encoding="utf-8"?>
<s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/">
<s:Body><u:GetProtocolInfo xmlns:u="$serviceType"></u:GetProtocolInfo></s:Body></s:Envelope>"""
        val connection = (URL(controlUrl).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 5000
            readTimeout = 5000
            doOutput = true
            setRequestProperty("Content-Type", "text/xml; charset=\"utf-8\"")
            setRequestProperty("SOAPACTION", "\"$serviceType#GetProtocolInfo\"")
        }
        val xml = try {
            connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val stream = if (connection.responseCode in 200..299) connection.inputStream else connection.errorStream
            stream.bufferedReader().use { it.readText() }
        } finally {
            connection.disconnect()
        }
        val result = mutableListOf<DlnaProtocolInfo>()
        val parser = Xml.newPullParser()
        parser.setInput(ByteArrayInputStream(xml.toByteArray(Charsets.UTF_8)), "UTF-8")
        var inSink = false
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> if (parser.name.equals("Sink", true)) inSink = true
                XmlPullParser.TEXT -> if (inSink) {
                    parser.text.split(',').map(String::trim).filter(String::isNotEmpty).forEach { entry ->
                        val parts = entry.split(':', limit = 4)
                        if (parts.size == 4) result += DlnaProtocolInfo(parts[0], parts[1], parts[2], parts[3])
                    }
                }
                XmlPullParser.END_TAG -> if (parser.name.equals("Sink", true)) inSink = false
            }
            event = parser.next()
        }
        return result
    }

    private fun httpGet(address: String): String {
        val connection = URL(address).openConnection() as HttpURLConnection
        connection.connectTimeout = 5000
        connection.readTimeout = 5000
        return try {
            connection.inputStream.bufferedReader().use { it.readText() }
        } finally {
            connection.disconnect()
        }
    }

    private fun resolveUrl(base: String, relative: String): String =
        URL(URL(base), relative).toString()
}
