#!/usr/bin/env python3
"""Wire Google Cast sessions to Nova's already-DSP-processed live PCM tap."""
from pathlib import Path
import re
import shutil

root = Path(".")
gradle = root / "app/build.gradle.kts"
g = gradle.read_text()
dependency = 'implementation("com.google.android.gms:play-services-cast-framework:22.3.1")'
if dependency not in g:
    anchor = "    implementation(libs.androidx.mediarouter)"
    if anchor not in g:
        raise SystemExit("Cast dependency insertion point not found.")
    g = g.replace(anchor, anchor + "\n    " + dependency, 1)
gradle.write_text(g)

provider_source = root / "NovaCastOptionsProvider.kt"
provider_target = root / "app/src/main/java/com/sadr/musicplayer/NovaCastOptionsProvider.kt"
if not provider_source.exists():
    raise SystemExit("NovaCastOptionsProvider source is missing.")
provider_target.parent.mkdir(parents=True, exist_ok=True)
shutil.copy2(provider_source, provider_target)

manifest = root / "app/src/main/AndroidManifest.xml"
m = manifest.read_text()
provider_meta = '<meta-data android:name="com.google.android.gms.cast.framework.OPTIONS_PROVIDER_CLASS_NAME" android:value="com.sadr.musicplayer.NovaCastOptionsProvider" />'
if "OPTIONS_PROVIDER_CLASS_NAME" not in m:
    m, count = re.subn(r"</application>", "        " + provider_meta + "\n    </application>", m, count=1)
    if count != 1:
        raise SystemExit("Could not add Cast OptionsProvider metadata to application manifest.")
manifest.write_text(m)

strings = root / "app/src/main/res/values/strings.xml"
d = strings.read_text()
if 'name="cast_receiver_app_id"' not in d:
    d = d.replace("</resources>", '    <string name="cast_receiver_app_id">CC1AD845</string>\n</resources>', 1)
strings.write_text(d)

service = root / "app/src/main/java/chromahub/rhythm/app/infrastructure/service/MediaPlaybackService.kt"
s = service.read_text()
imports_anchor = "import com.sadr.musicplayer.selectDlnaPcmHttpFormat"
cast_imports = """
import com.google.android.gms.cast.MediaInfo
import com.google.android.gms.cast.MediaLoadRequestData
import com.google.android.gms.cast.MediaMetadata as CastMediaMetadata
import com.google.android.gms.cast.framework.CastContext
import com.google.android.gms.cast.framework.CastSession
import com.google.android.gms.cast.framework.SessionManager
import com.google.android.gms.cast.framework.Session
import com.google.android.gms.cast.framework.SessionManagerListener
"""
if "import com.google.android.gms.cast.framework.CastContext" not in s:
    # Insert at the Kotlin package boundary. The upstream service import list
    # varies between pinned revisions and must not be tied to a DLNA helper.
    package_match = re.search(r"(?m)^package [^\\n]+\\n", s)
    if package_match is None:
        raise SystemExit("Kotlin package declaration not found for Cast imports.")
    s = s[:package_match.end()] + "\\n" + cast_imports.strip() + "\\n" + s[package_match.end():]

field_anchor = "    private var activeDlnaRenderer: DlnaRenderer? = null"
cast_fields = """
    @Volatile private var castPcmServer: DlnaPcmHttpServer? = null
    @Volatile private var activeCastSession: CastSession? = null
    @Volatile private var pendingCastSession: CastSession? = null
    private var castSessionManager: SessionManager? = null
    private val novaCastSessionListener = object : SessionManagerListener<Session> {
        override fun onSessionStarting(session: Session) = Unit
        override fun onSessionStarted(session: Session, sessionId: String) {
            val castSession = session as? CastSession ?: return
            runCatching { connectCastSession(castSession) }
                .onFailure { CrashReporter.recordDiagnosticError(applicationContext, "Chromecast DSP session start", it) }
        }
        override fun onSessionStartFailed(session: Session, error: Int) {
            CrashReporter.recordDiagnosticError(applicationContext, "Chromecast session start", IllegalStateException("Cast session start failed: $error"))
        }
        override fun onSessionEnding(session: Session) = Unit
        override fun onSessionEnded(session: Session, error: Int) { releaseCastPcmSession() }
        override fun onSessionResuming(session: Session, sessionId: String) = Unit
        override fun onSessionResumed(session: Session, wasSuspended: Boolean) {
            val castSession = session as? CastSession ?: return
            runCatching { connectCastSession(castSession) }
                .onFailure { CrashReporter.recordDiagnosticError(applicationContext, "Chromecast DSP session resume", it) }
        }
        override fun onSessionResumeFailed(session: Session, error: Int) {
            CrashReporter.recordDiagnosticError(applicationContext, "Chromecast session resume", IllegalStateException("Cast session resume failed: $error"))
        }
        override fun onSessionSuspended(session: Session, reason: Int) {
            rhythmPlayerEngineIfReadyMute(false)
        }
    }
"""
if "private val novaCastSessionListener" not in s:
    if field_anchor not in s:
        raise SystemExit("DLNA service fields not found for Cast integration.")
    s = s.replace(field_anchor, field_anchor + "\n" + cast_fields, 1)

register_anchor = "        appSettings = AppSettings.getInstance(applicationContext)"
register_code = """
        runCatching {
            val manager = CastContext.getSharedInstance(applicationContext).sessionManager
            manager.addSessionManagerListener(novaCastSessionListener, Session::class.java)
            castSessionManager = manager
            manager.currentCastSession?.takeIf { it.isConnected }?.let(::connectCastSession)
        }.onFailure { Log.w(TAG, "Google Cast initialization is unavailable", it) }
"""
if "CastContext.getSharedInstance(applicationContext).sessionManager" not in s:
    if register_anchor not in s:
        raise SystemExit("AppSettings initialization anchor not found.")
    s = s.replace(register_anchor, register_anchor + "\n" + register_code, 1)

methods_anchor = "    private class ServiceForwardingPlayer("
cast_methods = """
    val isCastOutputActive: Boolean
        get() = activeCastSession != null && castPcmServer != null

    private fun connectCastSession(session: CastSession) {
        if (!::rhythmPlayerEngine.isInitialized || !::player.isInitialized || !player.isPlaying) {
            // A Cast route may be selected before playback. Defer opening the PCM
            // stream until the local decoder and post-DSP tap are producing audio.
            pendingCastSession = session
            return
        }
        pendingCastSession = null
        val remote = session.remoteMediaClient
            ?: error("Chromecast media receiver is not ready")
        releaseDlnaSession(rescheduleTransitions = false)
        releaseCastPcmSession()
        rhythmPlayerEngine.setDlnaStreamingEnabled(true)
        if (::transitionController.isInitialized) transitionController.onDlnaOutputChanged(true)
        val source = DlnaActivePcmStreamSource { rhythmPlayerEngine.getActiveDlnaTap() }
        val server = DlnaPcmHttpServer(
            tap = source,
            streamFormat = DlnaPcmHttpFormat.WAV,
            onStreamCompleted = {
                serviceScope.launch(Dispatchers.Main.immediate) { releaseCastPcmSession() }
            },
            onFirstPacketWritten = {
                serviceScope.launch(Dispatchers.Main.immediate) {
                    if (activeCastSession === session) rhythmPlayerEngine.setDlnaMuted(true)
                }
            },
            onStreamFailed = { details ->
                serviceScope.launch(Dispatchers.Main.immediate) {
                    CrashReporter.recordDiagnosticError(
                        applicationContext,
                        "Chromecast DSP PCM stream",
                        IllegalStateException(details)
                    )
                    releaseCastPcmSession()
                }
            }
        )
        castPcmServer = server
        activeCastSession = session
        try {
            val mediaUrl = server.start()
            val item = player.currentMediaItem ?: error("No current track is available")
            val title = item.mediaMetadata.title?.toString()?.take(512) ?: "Unknown"
            val artist = item.mediaMetadata.artist?.toString()?.take(512).orEmpty()
            val metadata = CastMediaMetadata(CastMediaMetadata.MEDIA_TYPE_MUSIC_TRACK).apply {
                putString(CastMediaMetadata.KEY_TITLE, title)
                putString(CastMediaMetadata.KEY_ARTIST, artist)
            }
            val mediaInfo = MediaInfo.Builder(mediaUrl)
                .setContentType("audio/wav")
                .setStreamType(MediaInfo.STREAM_TYPE_LIVE)
                .setMetadata(metadata)
                .build()
            // Keep local audio audible until the first processed PCM packet reaches the Cast receiver.
            remote.load(
                MediaLoadRequestData.Builder()
                    .setMediaInfo(mediaInfo)
                    .setAutoplay(true)
                    .build()
            ).setResultCallback { result ->
                if (!result.status.isSuccess) {
                    CrashReporter.recordDiagnosticError(
                        applicationContext,
                        "Chromecast media LOAD",
                        IllegalStateException("Receiver rejected processed PCM stream: \${result.status.statusCode} \${result.status.statusMessage}")
                    )
                    releaseCastPcmSession()
                }
            }
        } catch (failure: Exception) {
            releaseCastPcmSession()
            throw failure
        }
    }

    private fun rhythmPlayerEngineIfReadyMute(muted: Boolean) {
        if (::rhythmPlayerEngine.isInitialized) rhythmPlayerEngine.setDlnaMuted(muted)
    }

    private fun releaseCastPcmSession() {
        pendingCastSession = null
        castPcmServer?.close()
        castPcmServer = null
        activeCastSession = null
        if (::rhythmPlayerEngine.isInitialized) {
            rhythmPlayerEngine.setDlnaStreamingEnabled(false)
            rhythmPlayerEngine.setDlnaMuted(false)
            if (::transitionController.isInitialized) transitionController.onDlnaOutputChanged(false)
        }
    }

    fun requestCastPause() {
        activeCastSession?.remoteMediaClient?.pause()
    }

    fun requestCastPlay() {
        activeCastSession?.remoteMediaClient?.play()
    }

    fun requestCastStop() {
        activeCastSession?.remoteMediaClient?.stop()
        releaseCastPcmSession()
    }

"""
if "private fun connectCastSession(session: CastSession)" not in s:
    if methods_anchor not in s:
        raise SystemExit("Service method insertion point not found for Cast integration.")
    s = s.replace(methods_anchor, cast_methods + methods_anchor, 1)

# Switching from an active Chromecast session to DLNA must stop the remote
# Cast media and release its HTTP PCM server before the DLNA server takes ownership.
dlna_connect_start = s.find("suspend fun connectDlnaRenderer(renderer: DlnaRenderer)")
dlna_release = s.find("        releaseDlnaSession(rescheduleTransitions = false)", dlna_connect_start)
if dlna_connect_start < 0 or dlna_release < 0:
    raise SystemExit("DLNA connection method anchor missing for output exclusivity patch.")
cast_cleanup = """        if (activeCastSession != null || castPcmServer != null) {
            activeCastSession?.remoteMediaClient?.stop()
            releaseCastPcmSession()
        }
"""
if cast_cleanup.strip() not in s[dlna_connect_start:dlna_release]:
    s = s[:dlna_release] + cast_cleanup + s[dlna_release:]

if "castSessionManager?.removeSessionManagerListener(novaCastSessionListener)" not in s:
    s = s.replace(
        '        instanceForWidgetAndLyricsOnly = null\n        Log.d(TAG, "Service being destroyed")',
        '        instanceForWidgetAndLyricsOnly = null\n        castSessionManager?.removeSessionManagerListener(novaCastSessionListener)\n        castSessionManager = null\n        releaseCastPcmSession()\n        Log.d(TAG, "Service being destroyed")',
        1
    )

s = s.replace(
    'serviceRef.get()?.takeIf { it.isDlnaOutputActive }?.requestDlnaPlay()\n            super.play()',
    'serviceRef.get()?.takeIf { it.isDlnaOutputActive }?.requestDlnaPlay()\n            serviceRef.get()?.takeIf { it.isCastOutputActive }?.requestCastPlay()\n            super.play()',
    1
)
s = s.replace(
    'serviceRef.get()?.takeIf { it.isDlnaOutputActive }?.requestDlnaPause()\n            super.pause()',
    'serviceRef.get()?.takeIf { it.isDlnaOutputActive }?.requestDlnaPause()\n            serviceRef.get()?.takeIf { it.isCastOutputActive }?.requestCastPause()\n            super.pause()',
    1
)
s = s.replace(
    'serviceRef.get()?.takeIf { it.isDlnaOutputActive }?.requestDlnaStop()\n            super.stop()',
    'serviceRef.get()?.takeIf { it.isDlnaOutputActive }?.requestDlnaStop()\n            serviceRef.get()?.takeIf { it.isCastOutputActive }?.requestCastStop()\n            super.stop()',
    1
)

playing_anchor = """            override fun onIsPlayingChanged(isPlaying: Boolean) {
                musicHapticsController?.isPlaybackActive = isPlaying"""
playing_replacement = """            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (isPlaying) {
                    pendingCastSession?.let { pending ->
                        runCatching { connectCastSession(pending) }
                            .onFailure { CrashReporter.recordDiagnosticError(applicationContext, "Chromecast deferred DSP session start", it) }
                    }
                }
                musicHapticsController?.isPlaybackActive = isPlaying"""
if "Chromecast deferred DSP session start" not in s:
    if playing_anchor not in s:
        raise SystemExit("Player listener anchor not found for deferred Chromecast startup.")
    s = s.replace(playing_anchor, playing_replacement, 1)

service.write_text(s)
print("Google Cast sessions now load Nova's live post-DSP PCM/WAV stream through the Default Media Receiver.")
