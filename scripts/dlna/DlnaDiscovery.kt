package com.sadr.musicplayer

import android.content.Context
import android.net.wifi.WifiManager
import android.util.Xml
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.delay
import org.xmlpull.v1.XmlPullParser
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.URI
import java.net.DatagramPacket
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.MulticastSocket
import java.net.NetworkInterface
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
    val sinkProtocols: List<DlnaProtocolInfo>,
    val avTransportType: String? = null,
    val avTransportControlUrl: String? = null,
    val avTransportScpdUrl: String? = null,
    val avTransportActions: Set<String> = emptySet()
) {
    fun supportsAvTransportAction(action: String): Boolean =
        avTransportActions.any { it.equals(action, ignoreCase = true) }
}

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
            val wifiAddress = findWifiAddress()
                ?: error("No IPv4 address was found for the Wi-Fi interface")
            val wifiInterface = NetworkInterface.getByInetAddress(wifiAddress)
                ?: error("The Wi-Fi network interface could not be identified")
            val locations = linkedSetOf<String>()
            MulticastSocket(null).use { socket ->
                socket.reuseAddress = true
                socket.bind(InetSocketAddress(wifiAddress, 0))
                socket.networkInterface = wifiInterface
                socket.soTimeout = 350
                socket.timeToLive = 2
                val destination = InetAddress.getByName("239.255.255.250")
                repeat(2) {
                    currentCoroutineContext().ensureActive()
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
                        currentCoroutineContext().ensureActive()
                        val buffer = ByteArray(8192)
                        val packet = DatagramPacket(buffer, buffer.size)
                        try {
                            socket.receive(packet)
                            val response = String(packet.data, 0, packet.length, StandardCharsets.US_ASCII)
                            response.lineSequence().firstOrNull {
                                it.startsWith("LOCATION:", ignoreCase = true)
                            }?.substringAfter(":")?.trim()?.takeIf {
                                it.startsWith("http://") || it.startsWith("https://")
                            }?.takeIf(::isValidRendererLocation)?.let { location ->
                                if (locations.size < MAX_RENDERER_LOCATIONS) locations.add(location)
                            }
                        } catch (_: java.net.SocketTimeoutException) {
                            // Continue until this discovery window closes.
                        }
                    }
                }
            }
            val renderers = mutableListOf<DlnaRenderer>()
            for (location in locations) {
                currentCoroutineContext().ensureActive()
                try {
                    renderers += readRenderer(location)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    // Ignore an unreachable or malformed renderer, but never swallow cancellation.
                }
            }
            renderers.distinctBy { it.location }
        } finally {
            if (lock.isHeld) lock.release()
        }
    }

    private fun findWifiAddress(): InetAddress? {
        val interfaces = NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
            .filter { network ->
                runCatching {
                    network.isUp && !network.isLoopback &&
                        networkInterfacePriority(network.name) != null
                }.getOrDefault(false)
            }
            .sortedBy { network ->
                networkInterfacePriority(network.name) ?: Int.MAX_VALUE
            }

        for (network in interfaces) {
            val addresses = network.inetAddresses
            while (addresses.hasMoreElements()) {
                val address = addresses.nextElement()
                if (address is Inet4Address &&
                    !address.isLoopbackAddress &&
                    !address.isLinkLocalAddress
                ) {
                    return address
                }
            }
        }
        return null
    }

    private fun readRenderer(location: String): DlnaRenderer {
        val description = httpGet(location)
        var friendlyName = URL(location).host
        var connectionManagerType: String? = null
        var connectionManagerControl: String? = null
        var avTransportType: String? = null
        var avTransportControl: String? = null
        var avTransportScpd: String? = null
        var baseUrl: String? = null

        val parser = Xml.newPullParser()
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL, false)
        parser.setInput(ByteArrayInputStream(description.toByteArray(Charsets.UTF_8)), "UTF-8")
        var event = parser.eventType
        var currentTag = ""
        var serviceType: String? = null
        var controlUrl: String? = null
        var scpdUrl: String? = null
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
                        "SCPDURL" -> scpdUrl = value
                    }
                }
                XmlPullParser.END_TAG -> {
                    if (parser.name == "service") {
                        if (serviceType?.contains("ConnectionManager", true) == true && controlUrl != null) {
                            connectionManagerType = serviceType
                            connectionManagerControl = controlUrl
                        }
                        if (serviceType?.contains("AVTransport", true) == true && controlUrl != null) {
                            avTransportType = serviceType
                            avTransportControl = controlUrl
                            avTransportScpd = scpdUrl
                        }
                        serviceType = null
                        controlUrl = null
                        scpdUrl = null
                    }
                    currentTag = ""
                }
            }
            event = parser.next()
        }

        val base = baseUrl ?: location
        val connectionEndpoint = connectionManagerControl?.let { resolveUrl(base, it) }
        val avTransportEndpoint = avTransportControl?.let { resolveUrl(base, it) }
        val avTransportScpdEndpoint = avTransportScpd?.let { resolveUrl(base, it) }
        val avTransportActions = avTransportScpdEndpoint?.let { scpd ->
            runCatching { parseUpnpActionNames(httpGet(scpd)) }.getOrDefault(emptySet())
        } ?: emptySet()
        val sink = if (connectionEndpoint != null && connectionManagerType != null) {
            getProtocolInfo(connectionEndpoint, connectionManagerType!!)
        } else emptyList()

        return DlnaRenderer(
            friendlyName = friendlyName,
            location = location,
            controlUrl = connectionEndpoint,
            sinkProtocols = sink,
            avTransportType = avTransportType,
            avTransportControlUrl = avTransportEndpoint,
            avTransportScpdUrl = avTransportScpdEndpoint,
            avTransportActions = avTransportActions
        )
    }

    private fun getProtocolInfo(controlUrl: String, serviceType: String): List<DlnaProtocolInfo> {
        val body = """<?xml version="1.0" encoding="utf-8"?>
<s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/">
<s:Body><u:GetProtocolInfo xmlns:u="$serviceType"></u:GetProtocolInfo></s:Body></s:Envelope>"""
        val connection = (URL(controlUrl).openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = false
            requestMethod = "POST"
            connectTimeout = 5000
            readTimeout = 5000
            doOutput = true
            setRequestProperty("Content-Type", "text/xml; charset=\"utf-8\"")
            setRequestProperty("SOAPACTION", "\"$serviceType#GetProtocolInfo\"")
        }
        val xml = try {
            connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val response = stream?.use { readBoundedUtf8(it, MAX_DESCRIPTION_BYTES) }.orEmpty()
            if (code !in 200..299) {
                val detail = describeSoapFault(response) ?: response.take(512)
                throw IllegalStateException("DLNA GetProtocolInfo failed (HTTP $code): $detail")
            }
            describeSoapFault(response)?.let { fault ->
                throw IllegalStateException("DLNA GetProtocolInfo SOAP fault: $fault")
            }
            response
        } finally {
            connection.disconnect()
        }
        val result = mutableListOf<DlnaProtocolInfo>()
        val parser = Xml.newPullParser()
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL, false)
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


    suspend fun setAvTransportUri(
        renderer: DlnaRenderer,
        mediaUrl: String,
        metadata: String = ""
    ) = withContext(Dispatchers.IO) {
        val serviceType = renderer.avTransportType
            ?: error("The renderer did not advertise an AVTransport service")
        val endpoint = renderer.avTransportControlUrl
            ?: error("The AVTransport control URL is unavailable")
        invokeSoap(
            endpoint,
            serviceType,
            "SetAVTransportURI",
            buildAvTransportUriArguments(mediaUrl, metadata, next = false)
        )
    }

    /**
     * Queue metadata and a distinct media resource for the following track.
     * This action is called only when the renderer's SCPD explicitly advertises it.
     */
    suspend fun setNextAvTransportUri(
        renderer: DlnaRenderer,
        mediaUrl: String,
        metadata: String = ""
    ) = withContext(Dispatchers.IO) {
        check(renderer.supportsAvTransportAction("SetNextAVTransportURI")) {
            "The renderer did not advertise support for queueing the next track"
        }
        val serviceType = renderer.avTransportType
            ?: error("The renderer did not advertise an AVTransport service")
        val endpoint = renderer.avTransportControlUrl
            ?: error("The AVTransport control URL is unavailable")
        invokeSoap(
            endpoint,
            serviceType,
            "SetNextAVTransportURI",
            buildAvTransportUriArguments(mediaUrl, metadata, next = true)
        )
    }

    suspend fun play(renderer: DlnaRenderer) = withContext(Dispatchers.IO) {
        invokeTransport(renderer, "Play", "<InstanceID>0</InstanceID><Speed>1</Speed>")
    }

    /**
     * SetAVTransportURI may leave some renderers in TRANSITIONING briefly.
     * Poll GetTransportInfo and issue Play only in a state where playback is valid.
     * Never send Stop blindly: it is not a safe recovery for NO_MEDIA_PRESENT or
     * unknown renderer states. Retry only an explicit UPnP 701 response.
     */
    suspend fun playWhenReady(renderer: DlnaRenderer): Unit = withContext(Dispatchers.IO) {
        var last701: DlnaUpnpActionException? = null
        repeat(4) { attempt ->
            val state = awaitTransportReady(renderer, timeoutMs = 2_000L)
            when (classifyDlnaPlayState(state)) {
                DlnaPlayState.ALREADY_PLAYING -> return@withContext
                DlnaPlayState.NO_MEDIA -> error(
                    "Sony still reports NO_MEDIA_PRESENT after SetAVTransportURI; the media URI or PCM stream was not accepted."
                )
                DlnaPlayState.UNSUPPORTED -> error(
                    "AVTransport state does not permit Play: ${state ?: "UNKNOWN"}"
                )
                DlnaPlayState.TRANSITIONING -> {
                    if (attempt == 3) {
                        error("The renderer is still TRANSITIONING after 8 seconds; Play was not sent.")
                    }
                    delay(500L)
                    return@repeat
                }
                DlnaPlayState.READY -> {
                    try {
                        invokeTransport(renderer, "Play", "<InstanceID>0</InstanceID><Speed>1</Speed>")
                        return@withContext
                    } catch (failure: Exception) {
                        val upnpFailure = failure as? DlnaUpnpActionException
                        if (upnpFailure?.upnpErrorCode != 701) throw failure
                        last701 = upnpFailure
                        if (attempt < 3) delay(650L)
                    }
                }
            }
        }
        throw last701 ?: IllegalStateException("DLNA Play could not start after checking the renderer state.")
    }

    private suspend fun awaitTransportReady(renderer: DlnaRenderer, timeoutMs: Long): String? {
        if (renderer.avTransportActions.isNotEmpty() &&
            !renderer.supportsAvTransportAction("GetTransportInfo")
        ) {
            error("The renderer did not advertise GetTransportInfo in its AVTransport capabilities; raw device response is required for further diagnosis.")
        }

        val deadline = System.nanoTime() + timeoutMs * 1_000_000L
        var lastState: String? = null
        var lastResponse: String? = null
        while (System.nanoTime() < deadline) {
            // Do not swallow SOAP/network errors here. Converting every failure to
            // null made the diagnostic misleadingly report UNKNOWN and hid the
            // actual HTTP status / UPnP fault returned by the renderer.
            val response = invokeTransport(
                renderer,
                "GetTransportInfo",
                "<InstanceID>0</InstanceID>"
            )
            lastResponse = response
            val state = parseCurrentTransportState(response)
            if (!state.isNullOrBlank()) {
                lastState = state
                if (!state.equals("TRANSITIONING", ignoreCase = true)) return state
            } else if (lastResponse.isNotBlank()) {
                val compact = lastResponse
                    .replace(Regex(">\\s+<"), "><")
                    .replace(Regex("\\s+"), " ")
                    .trim()
                    .take(700)
                // Keep polling briefly in case this renderer is still preparing,
                // but retain the actual response for a useful final diagnostic.
                if (System.nanoTime() + 300_000_000L >= deadline) {
                    error("GetTransportInfo returned a response, but CurrentTransportState could not be parsed from XML. Sony response: $compact")
                }
            }
            delay(300L)
        }
        if (lastState != null) return lastState
        val compact = lastResponse
            ?.replace(Regex(">\\s+<"), "><")
            ?.replace(Regex("\\s+"), " ")
            ?.trim()
            ?.take(700)
        error(
            "The renderer responded to GetTransportInfo, but CurrentTransportState was not found." +
                (compact?.let { " Sony response: $it" } ?: "")
        )
    }

    suspend fun pause(renderer: DlnaRenderer) = withContext(Dispatchers.IO) {
        invokeTransport(renderer, "Pause", "<InstanceID>0</InstanceID>")
    }

    suspend fun stop(renderer: DlnaRenderer) = withContext(Dispatchers.IO) {
        invokeTransport(renderer, "Stop", "<InstanceID>0</InstanceID>")
    }

    private fun invokeTransport(renderer: DlnaRenderer, action: String, arguments: String): String {
        val serviceType = renderer.avTransportType
            ?: error("The renderer did not advertise an AVTransport service")
        val endpoint = renderer.avTransportControlUrl
            ?: error("The AVTransport control URL is unavailable")
        return invokeSoap(endpoint, serviceType, action, arguments)
    }

    private fun invokeSoap(endpoint: String, serviceType: String, action: String, arguments: String): String {
        val body = """<?xml version="1.0" encoding="utf-8"?>
<s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/">
<s:Body><u:$action xmlns:u="$serviceType">$arguments</u:$action></s:Body></s:Envelope>"""
        val connection = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = false
            requestMethod = "POST"
            connectTimeout = 5000
            readTimeout = 7000
            doOutput = true
            setRequestProperty("Content-Type", "text/xml; charset=\"utf-8\"")
            setRequestProperty("SOAPACTION", "\"$serviceType#$action\"")
        }
        return try {
            connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val response = stream?.use { readBoundedUtf8(it, MAX_DESCRIPTION_BYTES) }.orEmpty()
            if (code !in 200..299) {
                val detail = describeSoapFault(response) ?: response.take(512)
                throw DlnaUpnpActionException(action, code, parseUpnpErrorCode(response), detail)
            }
            describeSoapFault(response)?.let { fault ->
                throw DlnaUpnpActionException(action, code, parseUpnpErrorCode(response), fault)
            }
            response
        } finally {
            connection.disconnect()
        }
    }

    private fun xmlEscape(value: String): String = value
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
        .replace("'", "&apos;")

    private fun httpGet(address: String): String {
        val connection = URL(address).openConnection() as HttpURLConnection
        connection.instanceFollowRedirects = false
        connection.connectTimeout = 5000
        connection.readTimeout = 5000
        return try {
            val declaredLength = connection.contentLengthLong
            require(declaredLength < 0L || declaredLength <= MAX_DESCRIPTION_BYTES) {
                "DLNA device description exceeds the size limit"
            }
            connection.inputStream.use { readBoundedUtf8(it, MAX_DESCRIPTION_BYTES) }
        } finally {
            connection.disconnect()
        }
    }

    private fun resolveUrl(base: String, relative: String): String =
        resolveRendererEndpoint(base, relative)
}



internal class DlnaUpnpActionException(
    val actionName: String,
    val httpStatus: Int,
    val upnpErrorCode: Int?,
    detail: String
) : IllegalStateException(
    "DLNA $actionName failed (HTTP $httpStatus): " +
        (upnpErrorCode?.let { "UPnP errorCode=$it: " } ?: "") + detail
)

internal enum class DlnaPlayState {
    READY,
    ALREADY_PLAYING,
    TRANSITIONING,
    NO_MEDIA,
    UNSUPPORTED
}

internal fun classifyDlnaPlayState(state: String?): DlnaPlayState =
    when (state?.uppercase(java.util.Locale.ROOT)) {
        "STOPPED", "PAUSED_PLAYBACK" -> DlnaPlayState.READY
        null -> DlnaPlayState.UNSUPPORTED
        "PLAYING" -> DlnaPlayState.ALREADY_PLAYING
        "TRANSITIONING" -> DlnaPlayState.TRANSITIONING
        "NO_MEDIA_PRESENT" -> DlnaPlayState.NO_MEDIA
        else -> DlnaPlayState.UNSUPPORTED
    }

/** Extract a numeric UPnP errorCode from a SOAP Fault without resolving XML entities. */
internal fun parseUpnpErrorCode(xml: String): Int? = runCatching {
    val factory = javax.xml.parsers.DocumentBuilderFactory.newInstance().apply {
        isNamespaceAware = true
        setFeature(javax.xml.XMLConstants.FEATURE_SECURE_PROCESSING, true)
        setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        setFeature("http://xml.org/sax/features/external-general-entities", false)
        setFeature("http://xml.org/sax/features/external-parameter-entities", false)
        runCatching { setAttribute("http://javax.xml.XMLConstants/property/accessExternalDTD", "") }
        runCatching { setAttribute("http://javax.xml.XMLConstants/property/accessExternalSchema", "") }
        isXIncludeAware = false
        isExpandEntityReferences = false
    }
    val document = factory.newDocumentBuilder().parse(
        ByteArrayInputStream(xml.toByteArray(Charsets.UTF_8))
    )
    val elements = document.getElementsByTagName("*")
    for (index in 0 until elements.length) {
        val element = elements.item(index) as? org.w3c.dom.Element ?: continue
        val name = (element.localName ?: element.tagName.substringAfter(':'))
            .lowercase(java.util.Locale.ROOT)
        if (name == "errorcode") return@runCatching element.textContent.trim().toIntOrNull()
    }
    null
}.getOrNull()

/** Read CurrentTransportState from a GetTransportInfo SOAP response.
 *
 * Android's platform DOM implementation is not consistent across API levels.
 * Parse with the same Android XmlPullParser used by the DLNA stack first, then
 * retain the hardened JAXP path as a JVM-unit-test fallback.
 */
internal fun parseCurrentTransportState(xml: String): String? {
    val androidResult = runCatching {
        val parser = Xml.newPullParser()
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL, false)
        parser.setInput(ByteArrayInputStream(xml.toByteArray(Charsets.UTF_8)), "UTF-8")
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.START_TAG &&
                parser.name.equals("CurrentTransportState", ignoreCase = true)
            ) {
                return@runCatching parser.nextText()
                    .filterNot { it.isISOControl() }
                    .trim()
                    .take(64)
                    .ifBlank { null }
            }
            event = parser.next()
        }
        null
    }.getOrNull()
    if (!androidResult.isNullOrBlank()) return androidResult

    // Local JVM tests run with Android framework stubs, so keep a secure JAXP
    // fallback there. Each optional parser feature is isolated because Android
    // DOM providers may reject Xerces-specific settings.
    return runCatching {
        val factory = javax.xml.parsers.DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
            runCatching { setFeature(javax.xml.XMLConstants.FEATURE_SECURE_PROCESSING, true) }
            runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
            runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
            runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
            runCatching { setAttribute("http://javax.xml.XMLConstants/property/accessExternalDTD", "") }
            runCatching { setAttribute("http://javax.xml.XMLConstants/property/accessExternalSchema", "") }
            runCatching { isXIncludeAware = false }
            isExpandEntityReferences = false
        }
        val document = factory.newDocumentBuilder().parse(
            ByteArrayInputStream(xml.toByteArray(Charsets.UTF_8))
        )
        val elements = document.getElementsByTagName("*")
        for (index in 0 until elements.length) {
            val element = elements.item(index) as? org.w3c.dom.Element ?: continue
            val name = (element.localName ?: element.tagName.substringAfter(':'))
                .lowercase(java.util.Locale.ROOT)
            if (name == "currenttransportstate") {
                return@runCatching element.textContent.orEmpty()
                    .filterNot { it.isISOControl() }
                    .trim()
                    .take(64)
                    .ifBlank { null }
            }
        }
        null
    }.getOrNull()
}

/** Return a readable UPnP SOAP Fault, or null when the response has no Fault element. */
internal fun describeSoapFault(xml: String): String? = runCatching {
    // Use JAXP so this helper can also run in local JVM unit tests.
    val factory = javax.xml.parsers.DocumentBuilderFactory.newInstance().apply {
        isNamespaceAware = true
        setFeature(javax.xml.XMLConstants.FEATURE_SECURE_PROCESSING, true)
        setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        setFeature("http://xml.org/sax/features/external-general-entities", false)
        setFeature("http://xml.org/sax/features/external-parameter-entities", false)
        // Optional JAXP attributes vary across Android parser implementations.
        runCatching { setAttribute("http://javax.xml.XMLConstants/property/accessExternalDTD", "") }
        runCatching { setAttribute("http://javax.xml.XMLConstants/property/accessExternalSchema", "") }
        isXIncludeAware = false
        isExpandEntityReferences = false
    }
    val document = factory.newDocumentBuilder().parse(
        ByteArrayInputStream(xml.toByteArray(Charsets.UTF_8))
    )
    val allElements = document.getElementsByTagName("*")
    var fault: org.w3c.dom.Element? = null
    for (index in 0 until allElements.length) {
        val element = allElements.item(index) as? org.w3c.dom.Element ?: continue
        val name = (element.localName ?: element.tagName.substringAfter(':'))
            .lowercase(java.util.Locale.ROOT)
        if (name == "fault") {
            fault = element
            break
        }
    }
    val faultElement = fault ?: return@runCatching null
    val descendants = faultElement.getElementsByTagName("*")
    val fields = linkedMapOf<String, String>()
    val interesting = setOf("faultcode", "faultstring", "errorcode", "errordescription")
    for (index in 0 until descendants.length) {
        val element = descendants.item(index) as? org.w3c.dom.Element ?: continue
        val name = (element.localName ?: element.tagName.substringAfter(':'))
            .lowercase(java.util.Locale.ROOT)
        if (name in interesting) {
            val value = element.textContent.orEmpty()
                .filterNot { it.isISOControl() }
                .replace(Regex("\\s+"), " ")
                .trim()
                .take(512)
            if (value.isNotEmpty()) fields[name] = value
        }
    }
    listOf("faultstring", "errordescription", "faultcode", "errorcode")
        .mapNotNull(fields::get)
        .distinct()
        .joinToString(" | ")
        .take(1024)
        .ifBlank { "Unspecified SOAP Fault" }
}.getOrNull()

/** Resolve a UPnP control URL while refusing non-HTTP schemes and credentials. */
internal fun resolveRendererEndpoint(base: String, relative: String): String {
    val resolved = URI(base).resolve(relative).normalize()
    require(resolved.scheme.equals("http", true) || resolved.scheme.equals("https", true)) {
        "DLNA control endpoint must use HTTP or HTTPS"
    }
    require(!resolved.host.isNullOrBlank() && resolved.userInfo == null) {
        "DLNA control endpoint must have a host and no embedded credentials"
    }
    require(resolved.port in -1..65535) { "DLNA control endpoint has an invalid port" }
    return resolved.toASCIIString()
}

private const val MAX_RENDERER_LOCATIONS = 32
private const val MAX_DESCRIPTION_BYTES = 1024 * 1024

/** Accept only ordinary HTTP(S) SSDP description URLs without embedded credentials. */
internal fun isValidRendererLocation(location: String): Boolean = runCatching {
    val uri = URI(location)
    (uri.scheme.equals("http", true) || uri.scheme.equals("https", true)) &&
        !uri.host.isNullOrBlank() &&
        uri.userInfo == null &&
        uri.port in -1..65535
}.getOrDefault(false)

/** Read a bounded UTF-8 response so malformed devices cannot exhaust app memory. */
internal fun readBoundedUtf8(input: InputStream, maxBytes: Int): String {
    val output = ByteArrayOutputStream()
    val buffer = ByteArray(8192)
    var total = 0
    while (true) {
        val count = input.read(buffer)
        if (count < 0) break
        total += count
        require(total <= maxBytes) { "DLNA XML response exceeds the size limit" }
        output.write(buffer, 0, count)
    }
    return output.toString(Charsets.UTF_8.name())
}


/**
 * Read action names from a UPnP service description (SCPD).
 * A missing, malformed, or unsafe description produces an empty capability set;
 * renderer discovery itself remains usable for the actions already implemented.
 */
internal fun parseUpnpActionNames(xml: String): Set<String> = runCatching {
    val factory = javax.xml.parsers.DocumentBuilderFactory.newInstance().apply {
        isNamespaceAware = true
        setFeature(javax.xml.XMLConstants.FEATURE_SECURE_PROCESSING, true)
        setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        setFeature("http://xml.org/sax/features/external-general-entities", false)
        setFeature("http://xml.org/sax/features/external-parameter-entities", false)
        runCatching { setAttribute("http://javax.xml.XMLConstants/property/accessExternalDTD", "") }
        runCatching { setAttribute("http://javax.xml.XMLConstants/property/accessExternalSchema", "") }
        isXIncludeAware = false
        isExpandEntityReferences = false
    }
    val document = factory.newDocumentBuilder().parse(
        ByteArrayInputStream(xml.toByteArray(Charsets.UTF_8))
    )
    val elements = document.getElementsByTagName("*")
    val actions = linkedSetOf<String>()
    for (index in 0 until elements.length) {
        val action = elements.item(index) as? org.w3c.dom.Element ?: continue
        val actionTag = (action.localName ?: action.tagName.substringAfter(':'))
            .lowercase(java.util.Locale.ROOT)
        if (actionTag != "action") continue
        for (childIndex in 0 until action.childNodes.length) {
            val child = action.childNodes.item(childIndex) as? org.w3c.dom.Element ?: continue
            val childTag = (child.localName ?: child.tagName.substringAfter(':'))
                .lowercase(java.util.Locale.ROOT)
            if (childTag != "name") continue
            val name = child.textContent.orEmpty().trim()
            if (name.matches(Regex("[A-Za-z][A-Za-z0-9_]*"))) actions += name
            break
        }
    }
    actions
}.getOrDefault(emptySet())


/** Build escaped SOAP arguments for current or next AVTransport media resources. */
internal fun buildAvTransportUriArguments(
    mediaUrl: String,
    metadata: String,
    next: Boolean
): String {
    fun escape(value: String): String = value
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
        .replace("'", "&apos;")
    val uriTag = if (next) "NextURI" else "CurrentURI"
    val metadataTag = if (next) "NextURIMetaData" else "CurrentURIMetaData"
    return "<InstanceID>0</InstanceID><$uriTag>${escape(mediaUrl)}</$uriTag>" +
        "<$metadataTag>${escape(metadata)}</$metadataTag>"
}
