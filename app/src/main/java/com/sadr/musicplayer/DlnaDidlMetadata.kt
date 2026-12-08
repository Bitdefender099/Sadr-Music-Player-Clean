package com.sadr.musicplayer

/**
 * Build DIDL-Lite metadata for one local audio resource.
 *
 * The same builder is used for the current and queued-next track so the
 * renderer receives consistent title, artist, and album fields.
 */
internal fun buildDlnaDidlMetadata(
    mediaUrl: String,
    mimeType: String,
    title: String,
    artist: String? = null,
    album: String? = null,
    /** Fourth protocolInfo field; use the renderer's advertised value so strict renderers accept the resource. */
    additionalInfo: String = "*"
): String {
    fun escapeXml(value: String): String = value
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
        .replace("'", "&apos;")

    val artistTag = artist?.takeIf(String::isNotBlank)
        ?.let { "<upnp:artist>${escapeXml(it)}</upnp:artist>" }.orEmpty()
    val albumTag = album?.takeIf(String::isNotBlank)
        ?.let { "<upnp:album>${escapeXml(it)}</upnp:album>" }.orEmpty()

    return """<DIDL-Lite xmlns="urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/" xmlns:dc="http://purl.org/dc/elements/1.1/" xmlns:upnp="urn:schemas-upnp-org:metadata-1-0/upnp/"><item id="0" parentID="0" restricted="1"><dc:title>${escapeXml(title)}</dc:title>$artistTag$albumTag<upnp:class>object.item.audioItem.musicTrack</upnp:class><res protocolInfo="http-get:*:${escapeXml(mimeType)}:${escapeXml(additionalInfo.ifBlank { "*" })}">${escapeXml(mediaUrl)}</res></item></DIDL-Lite>"""
}
