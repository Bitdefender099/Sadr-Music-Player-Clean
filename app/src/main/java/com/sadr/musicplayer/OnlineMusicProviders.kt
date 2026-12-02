package com.sadr.musicplayer

/**
 * Public service directory for Nova AI.
 *
 * These entries deliberately distinguish opening a provider's official client
 * from a licensed in-app streaming integration. A provider must grant Nova AI
 * API/SDK access and commercial distribution rights before its audio can be
 * played inside Nova AI.
 */
data class OnlineMusicProvider(
    val id: String,
    val name: String,
    val website: String,
    val integrationStatus: String,
    val note: String
)

object OnlineMusicProviders {
    val all = listOf(
        OnlineMusicProvider(
            id = "tidal",
            name = "TIDAL",
            website = "https://listen.tidal.com/",
            integrationStatus = "نامزد اصلی برای اتصال رسمی",
            note = "API و SDK رسمی اندروید و OAuth دارد؛ اتصال واقعی نیازمند ثبت Nova AI، دریافت اعتبارنامه و تأیید مجوزهای لازم است."
        ),
        OnlineMusicProvider(
            id = "apple_music",
            name = "Apple Music",
            website = "https://music.apple.com/",
            integrationStatus = "قابل بررسی برای اندروید",
            note = "MusicKit و API رسمی دارد؛ توکن توسعه‌دهنده، مجوز کاربر و بررسی قابلیت‌های پخش اندروید لازم است."
        ),
        OnlineMusicProvider(
            id = "soundcloud",
            name = "SoundCloud",
            website = "https://soundcloud.com/",
            integrationStatus = "نیازمند مجوز تجاری کتبی",
            note = "OAuth 2.1 و API پخش دارد، اما استفاده تجاری از API عموماً مجاز نیست مگر با تأیید صریح SoundCloud."
        ),
        OnlineMusicProvider(
            id = "spotify",
            name = "Spotify",
            website = "https://open.spotify.com/",
            integrationStatus = "پخش یکپارچه تجاری فعلاً قابل اتکا نیست",
            note = "سیاست رسمی Spotify، ادغام‌های تجاری پخش را محدود می‌کند و محتوای آن نباید توسط DSP برنامه تغییر کند."
        ),
        OnlineMusicProvider(
            id = "amazon_music",
            name = "Amazon Music",
            website = "https://music.amazon.com/",
            integrationStatus = "دسترسی محدود و نیازمند تأیید",
            note = "Web API در بتای بسته است و محصول باید توسط Amazon بررسی و تأیید شود."
        ),
        OnlineMusicProvider(
            id = "youtube_music",
            name = "YouTube Music",
            website = "https://music.youtube.com/",
            integrationStatus = "فعلاً فقط بازکردن سرویس رسمی",
            note = "API عمومی رسمی برای پخش کامل کاتالوگ در یک موزیک‌پلیر مستقل در دسترس نیست؛ از روش‌های استخراج یا دورزدن استفاده نمی‌کنیم."
        )
    )
}
