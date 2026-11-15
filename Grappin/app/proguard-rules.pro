# R8 rules of the release build (and of the `minifiedDebug` build the CI runs the device tests on, see app/build.gradle.kts).
#
# Principle: AndroidX libraries (Room, WorkManager, Media3, Compose, Glance, Coil, Lifecycle, ...), OkHttp / Okio and kotlinx.coroutines
# ship their own consumer rules inside their AAR/JAR; none is repeated here. Only what a library does NOT cover is listed, each block
# with the reason. Rules are deliberately by package for the libraries that rely on reflection or on name lookups (shrinking them gains
# little next to the ~80 MB of native yt-dlp / python / ffmpeg libraries, and a missing class only shows on a device).
#
# `proguard-android-optimize.txt` (the AGP default, included from build.gradle.kts) already keeps: Activity/Service/Receiver/Provider
# subclasses used by the manifest (AGP also generates keeps from the manifest), native methods, Parcelable.CREATOR, Enum.values()/valueOf()
# signatures, Serializable members, View constructors used by inflation.

# ---- Crash reports -------------------------------------------------------------------------------------------------------------
# Readable stack traces after de-obfuscation (mapping.txt) and exception class names in the messages shown to the user:
# the app displays `e.message ?: e.javaClass.simpleName` for failed downloads, backups, plugins and updates.
-keepattributes SourceFile,LineNumberTable,Signature,InnerClasses,EnclosingMethod,*Annotation*,RuntimeVisibleAnnotations
-renamesourcefileattribute SourceFile
-keepnames class * extends java.lang.Throwable

# ---- Enums persisted or parsed by name ---------------------------------------------------------------------------------------------
# DownloadStatus (Room TypeConverter: DownloadStatus.valueOf(string)), DownloadKind, Priority, MediaPreset, ThemeMode, ExistsPolicy,
# DuplicatePolicy, FtpEncoding, EngineChannel, PauseReason, update Result, ... are stored as their NAME (Room columns, SharedPreferences,
# the JSON of Backup.kt / RulesJson.kt / Sessions.kt / MediaOptions.kt) and read back with valueOf / entries.firstOrNull { it.name == x }.
# R8 renames enum constants (and may unbox enums), which would silently turn every stored value into "unknown". Keeping the constants
# of every app enum is cheap and covers any enum added later.
-keepclassmembers enum app.grappin.** {
    <fields>;
    public static **[] values();
    public static ** valueOf(java.lang.String);
}

# ---- WorkManager workers ---------------------------------------------------------------------------------------------------------
# Instantiated by class name (Class.forName + (Context, WorkerParameters) constructor) from the persisted work spec. WorkManager's
# consumer rules cover subclasses of ListenableWorker; stated here as well for the app's own workers (UpdateWorker, ScheduleWorker, ...).
-keep class app.grappin.** extends androidx.work.ListenableWorker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}

# ---- Glance widget ---------------------------------------------------------------------------------------------------------------
# Glance stores the GlanceAppWidget provider class NAME (widget state / pinned widget ids) and loads it back by name: it must keep
# its name (the receiver is already kept by the manifest rules).
-keepnames class app.grappin.comfort.widget.GrappinWidget
-keepnames class app.grappin.player.widget.PlayerWidget
# Widget click callbacks (ToggleAllAction, PlayerWidgetFavoriteAction, PlayerWidgetShuffleAction, PlayerWidgetTransportAction) are instantiated by class name from the broadcast extras.
-keep class * implements androidx.glance.appwidget.action.ActionCallback { <init>(); }

# ---- Room ------------------------------------------------------------------------------------------------------------------------
# Room's consumer rules keep RoomDatabase subclasses (the generated AppDatabase_Impl is loaded by name). The generated DAOs/converters
# are called directly (no reflection); the entities' column names are strings baked in at compile time, not field names.

# ---- youtubedl-android (com.yausername.*) -----------------------------------------------------------------------------------------
# The library ships NO consumer rules. It is small (~38 KB) and binds yt-dlp's JSON into VideoInfo/VideoFormat/... with Jackson
# (reflection on field/accessor names), so keep it whole together with Jackson (below). Its native helper libraries are loaded by
# file name from jniLibs, which R8 does not touch.
-keep class com.yausername.** { *; }
-keep interface com.yausername.** { *; }

# Jackson (a dependency of youtubedl-android): ObjectMapper builds its serializers/deserializers by reflection and probes optional
# Java 7+/Kotlin/Joda support classes by name. Not shrinking it avoids a failure that would only show when yt-dlp is updated.
-keep class com.fasterxml.jackson.** { *; }
-keep interface com.fasterxml.jackson.** { *; }
-keepclassmembers class * {
    @com.fasterxml.jackson.annotation.* <fields>;
    @com.fasterxml.jackson.annotation.* <init>(...);
}

# ---- BouncyCastle (SFTP: key exchange, host key and cipher algorithms) -----------------------------------------------------------
# BouncyCastleProvider registers its algorithms by class NAME ("org.bouncycastle.jcajce.provider.digest.SHA256$Mappings", ...) and the
# JCA instantiates them reflectively through Security.getProvider("BC"); sshj looks algorithms up by JCA name. BouncyCastle's own
# documentation says to keep the whole library. (~+3 MB of dex, negligible against the native payload.)
-keep class org.bouncycastle.** { *; }
-keep interface org.bouncycastle.** { *; }

# ---- sshj (SFTP) ------------------------------------------------------------------------------------------------------------------
# Transport/MAC/cipher/KEX factories are `Factory.Named` objects found by their algorithm name, key types and SSH packets are matched
# through enums and class literals, and the SecurityUtils class loads BouncyCastle by name. Keep the whole library (+ its ASN.1 helper).
-keep class net.schmizz.** { *; }
-keep interface net.schmizz.** { *; }
-keep class com.hierynomus.** { *; }
-keep interface com.hierynomus.** { *; }
# sshj's Ed25519 implementation (net.i2p.crypto.eddsa) registers an "EdDSA" JCA provider and is looked up by algorithm name.
-keep class net.i2p.crypto.eddsa.** { *; }

# ---- Apache Commons Net (FTP / FTPS) ----------------------------------------------------------------------------------------------
# DefaultFTPFileEntryParserFactory creates the listing parser with Class.forName(<class name string>), and FTPClientConfig names the
# system types by string; keep the library so the parser lookup works on every server type.
-keep class org.apache.commons.net.** { *; }

# ---- Apache Commons Compress / XZ / junrar / zip4j (archive extraction) ------------------------------------------------------------
# Commons Compress finds archive/compressor providers with ServiceLoader and builds the 7z coders from their method ids; the optional
# codecs (zstd, brotli) are not bundled (see -dontwarn below). junrar and zip4j are not known to use reflection: they are kept whole
# only as a precaution, because archive extraction is a rarely used path nobody would notice breaking before a release (they are small).
-keep class org.apache.commons.compress.** { *; }
-keep class org.tukaani.xz.** { *; }
-keep class com.github.junrar.** { *; }
-keep class net.lingala.zip4j.** { *; }

# ---- Missing classes (-dontwarn) --------------------------------------------------------------------------------------------------
# Exactly the list R8 reports as missing (app/build/outputs/mapping/release/missing_rules.txt); every entry is an OPTIONAL dependency
# or a JDK-only class that the library reaches only behind a try/catch, a class-presence probe or a code path Android never takes.
# Nothing here hides a class the app itself needs: the app has no reference to any of them.

# Commons Compress optional codecs: zstd-jni and the brotli decoder are not bundled (the app extracts zip / 7z / rar only).
-dontwarn com.github.luben.zstd.**
-dontwarn org.brotli.dec.**
# Commons Compress pack200 (Java archive format, unused) is built on ASM, which is not bundled.
-dontwarn org.objectweb.asm.**
# Jackson: optional JDK modules (java.beans annotations, the org.w3c.dom bootstrap API) that Android does not have; Jackson tests
# for the classes and skips the Java 7 / DOM helpers when they are absent.
-dontwarn java.beans.ConstructorProperties
-dontwarn java.beans.Transient
-dontwarn org.w3c.dom.bootstrap.DOMImplementationRegistry
# sshj GSS-API / Kerberos authentication ("gssapi-with-mic", net.schmizz.sshj.userauth.method.AuthGssApiWithMic): it needs JDK-only
# classes (javax.security.auth.login, org.ietf.jgss) that Android does not have; the app authenticates with a password or a key only
# (SftpConnector) and never builds that method, so the missing classes are never loaded.
-dontwarn javax.security.auth.login.LoginContext
-dontwarn org.ietf.jgss.**
# eddsa (sshj's Ed25519): EdDSAEngine.engineInitVerify mentions the JDK-internal sun.security.x509.X509Key for a JDK-specific key
# encoding; Android has no such class, and the key objects sshj hands it on Android are the library's own EdDSA keys.
-dontwarn sun.security.x509.X509Key

# ---- Readium Kotlin toolkit (EPUB reader) -------------------------------------------------------------------------------------------
# The navigator / streamer / shared AARs (3.0.3) ship no consumer rules: the views their layouts inflate by name are kept by the rules
# AAPT generates from those layouts, and nothing else of the toolkit is looked up by reflection (checked with :app:minifyReleaseWithR8:
# no missing class, no warning). The page scripts call back into
# Kotlin through @JavascriptInterface methods, which are looked up by name by the WebView: AGP's default rules keep them, restated here
# for the navigator because a renamed bridge method would only show as a reader whose pages do not react.
-keepclassmembers class org.readium.r2.navigator.** {
    @android.webkit.JavascriptInterface <methods>;
}

# ---- NewPipeExtractor (search and stream addresses of YouTube / SoundCloud) ------------------------------------------------------
# Rules of the NewPipe app for its extractor. The Rhino JavaScript engine (it runs YouTube's signature / throttling functions) finds
# its classes, the ScriptEngine factory and the Java-to-JS bridge by name; the timeago patterns are looked up by class name from the
# locale; the extractor's own model classes are serialised and read back by reflection-free code but are small: kept whole with the
# protobuf-generated messages of the YouTube protos.
-keep class org.schabi.newpipe.extractor.timeago.patterns.** { *; }
-keep class org.mozilla.javascript.** { *; }
-keep class org.mozilla.classfile.ClassFileWriter
-keep class javax.script.** { *; }
-keep class org.schabi.newpipe.extractor.services.youtube.protos.** { *; }
-keep class org.schabi.newpipe.extractor.exceptions.** { *; }
-dontwarn org.mozilla.javascript.JavaToJSONConverters
-dontwarn org.mozilla.javascript.tools.**
-dontwarn javax.script.**
-dontwarn jdk.dynalink.**
-dontwarn java.beans.**
-dontwarn javax.lang.model.**
-dontwarn com.google.errorprone.annotations.**
